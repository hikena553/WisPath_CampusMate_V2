import json
import logging
from datetime import date, datetime, timedelta

from fastapi import APIRouter, Depends, HTTPException, Query
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user, require_role
from app.models.user import User, UserRole
from app.models.leave import LeaveRequest, LeaveStatus
from app.models.teacher_task import TaskSourceType
from app.schemas.leave import (
    LeaveApprove,
    LeaveRequestCreate,
    LeaveRequestOut,
    LeaveStats,
    LeaveStatsItem,
)
from app.services import teacher_task_service
from app.services import learning_event_service
from app.services.leave_suggestion import build_leave_suggestion
from app.services.realtime import hub as realtime_hub
from app.services.llm_service import _get_client, _get_llm_config
from app.services.prompts import build_leave_analysis_prompt
from app.utils.enum_helpers import safe_enum_val, safe_enum_str

logger = logging.getLogger(__name__)

router = APIRouter(prefix="/api/leave", tags=["leave"])

# 同生频繁请假识别：窗口期内非驳回请假达到阈值即生成跟进提醒
FREQUENT_LEAVE_THRESHOLD = 3
FREQUENT_LEAVE_WINDOW_DAYS = 30


def _maybe_alert_frequent_leave(db: Session, teacher_id: int, student: User, leave: LeaveRequest) -> None:
    """同生频繁请假 → 生成 alert 待办任务。

    幂等：任务唯一键为 (alert, student_id, teacher_id)，同一学生只保留一条未办结提醒，
    不会因每次审批重复堆积。
    """
    db.commit()
    window_start = datetime.now() - timedelta(days=FREQUENT_LEAVE_WINDOW_DAYS)
    recent = db.query(LeaveRequest).filter(
        LeaveRequest.student_id == student.id,
        LeaveRequest.created_at >= window_start,
        LeaveRequest.status != LeaveStatus.REJECTED,
    ).count()
    if recent < FREQUENT_LEAVE_THRESHOLD:
        return
    try:
        teacher_task_service.create_task(
            db,
            teacher_id=teacher_id,
            title=f"频繁请假跟进：{student.name}",
            detail=f"近{FREQUENT_LEAVE_WINDOW_DAYS}天内已有{recent}次请假，建议了解原因并跟踪学业与心理状态",
            student_id=student.id,
            due_at=date.today() + timedelta(days=1),
            source_type=TaskSourceType.ALERT,
            source_id=student.id,
        )
    except Exception:  # 提醒失败不得影响审批主流程
        logger.warning("频繁请假提醒任务创建失败 student=%s", student.id, exc_info=True)


def _to_out(r: LeaveRequest, student_name: str = "") -> LeaveRequestOut:
    return LeaveRequestOut(
        id=r.id,
        student_id=r.student_id,
        student_name=student_name,
        start_date=r.start_date,
        end_date=r.end_date,
        reason=r.reason,
        leave_type=safe_enum_val(r.leave_type),
        status=safe_enum_val(r.status),
        reject_reason=r.reject_reason,
        return_confirmed=bool(r.return_confirmed),
        return_confirmed_at=r.return_confirmed_at.isoformat() if r.return_confirmed_at else None,
        created_at=r.created_at.isoformat() if r.created_at else "",
        updated_at=r.updated_at.isoformat() if r.updated_at else "",
    )


@router.get("/my", response_model=list[LeaveRequestOut])
def list_my_requests(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    requests = db.query(LeaveRequest).filter(LeaveRequest.student_id == user.id).order_by(LeaveRequest.created_at.desc()).all()
    result = []
    for r in requests:
        result.append(_to_out(r, user.name))
    return result


@router.post("/create", response_model=LeaveRequestOut)
def create_leave(req: LeaveRequestCreate, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    today = date.today()
    if req.start_date < today:
        raise HTTPException(status_code=400, detail="开始日期不能早于今天")
    if req.end_date < req.start_date:
        raise HTTPException(status_code=400, detail="结束日期不能早于开始日期")
    if (req.end_date - req.start_date).days > 14:
        raise HTTPException(status_code=400, detail="请假时长不能超过15天")
    leave = LeaveRequest(
        student_id=user.id,
        start_date=req.start_date,
        end_date=req.end_date,
        reason=req.reason,
        leave_type=req.leave_type,
    )
    db.add(leave)
    db.flush()
    # 学情数据底座：单点写入（旁路，失败不影响主流程）
    learning_event_service.emit(
        db,
        actor_id=user.id,
        verb="leave.apply",
        object_type="leave",
        object_id=leave.id,
        context={
            "leave_type": safe_enum_val(leave.leave_type),
            "start_date": str(leave.start_date),
            "end_date": str(leave.end_date),
            "days": (req.end_date - req.start_date).days + 1,
        },
    )
    db.commit()
    db.refresh(leave)
    # 学生提交假条 → 导师工作台「待请假」立即可见（无需等轮询）
    if user.tutor_id:
        realtime_hub.publish(user.tutor_id, ["teacher-approval", "teacher-dashboard"])
    return _to_out(leave, user.name)


@router.delete("/{leave_id}")
def delete_leave(leave_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    """学生撤销请假：只允许撤销待审批记录，已通过/已驳回的假条是审批留痕。"""
    leave = db.query(LeaveRequest).filter(LeaveRequest.id == leave_id, LeaveRequest.student_id == user.id).first()
    if not leave:
        raise HTTPException(status_code=404, detail="请假申请不存在")
    if leave.status != LeaveStatus.PENDING:
        raise HTTPException(status_code=400, detail="只能撤销待审批的请假申请")
    db.delete(leave)
    db.commit()
    if user.tutor_id:
        realtime_hub.publish(user.tutor_id, ["teacher-approval", "teacher-dashboard"])
    return {"message": "已撤销"}


@router.get("/pending", response_model=list[LeaveRequestOut])
def list_pending(
    student_id: int | None = Query(None, description="按学生过滤，闭环用"),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    query = db.query(LeaveRequest).filter(LeaveRequest.status == LeaveStatus.PENDING)
    if user.role != UserRole.ADMIN:
        student_ids = [s.id for s in db.query(User).filter(User.tutor_id == user.id).all()]
        if student_ids:
            query = query.filter(LeaveRequest.student_id.in_(student_ids))
        else:
            query = query.filter(False)
    if student_id is not None:
        query = query.filter(LeaveRequest.student_id == student_id)
    requests = query.order_by(LeaveRequest.created_at.desc()).all()
    result = []
    for r in requests:
        student = db.query(User).filter(User.id == r.student_id).first()
        result.append(_to_out(r, student.name if student else ""))
    return result


@router.post("/{leave_id}/review")
def review_leave(leave_id: int, req: LeaveApprove, user: User = Depends(require_role(UserRole.ADMIN)), db: Session = Depends(get_db)):
    leave = db.query(LeaveRequest).filter(LeaveRequest.id == leave_id).first()
    if not leave:
        raise HTTPException(status_code=404, detail="请假申请不存在")
    if user.role != UserRole.ADMIN:
        student = db.query(User).filter(User.id == leave.student_id).first()
        if not student or student.tutor_id != user.id:
            raise HTTPException(status_code=403, detail="无权审批该请假")
    if req.action not in ("approve", "reject"):
        raise HTTPException(status_code=400, detail="无效操作")
    # 统一审批引擎：默认单级（导师），多级流程配置后会自动往下一级流转
    from app.services import approval_engine

    try:
        result = approval_engine.act(
            db,
            business_type="leave",
            business_id=leave.id,
            applicant_id=leave.student_id,
            user=user,
            action=req.action,
            comment=req.reject_reason or "",
        )
    except PermissionError as exc:
        raise HTTPException(status_code=403, detail=str(exc))
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    if not result["final"]:
        realtime_hub.publish(user.id, ["teacher-approval", "teacher-dashboard"])
        return {"message": result["message"]}
    leave.tutor_id = user.id
    if result["status"] == "approved":
        leave.status = LeaveStatus.APPROVED
    else:
        leave.status = LeaveStatus.REJECTED
        leave.reject_reason = req.reject_reason or ""
    student = db.query(User).filter(User.id == leave.student_id).first()
    if student:
        from app.models.notification import NotificationType
        from app.services.notification_service import send_notification
        send_notification(
            db, student.id,
            title="请假审批结果",
            content=(
                f"你的请假申请（{safe_enum_val(leave.leave_type)}，"
                f"{leave.start_date}~{leave.end_date}）已{'通过' if leave.status.value == 'approved' else '未通过'}"
                + (f"，原因：{leave.reject_reason}" if leave.status.value == "rejected" else "")
            ),
            notification_type=NotificationType.LEAVE,
            # 原指旧「工作台」，该页已下线；请假结果落到学业中心 · 请假服务子页（含全部申请记录）
            link="/student/schedule?tab=service",
            related_id=leave.id,
            sender_id=user.id,
            sms_template="请假审批结果通知",
        )
    else:
        db.commit()
    # 闭环（模块 5）：同生频繁请假 → 生成 alert 跟进任务
    if student and leave.status == LeaveStatus.APPROVED:
        _maybe_alert_frequent_leave(db, student.tutor_id or user.id, student, leave)
    # 家长共享：审批结果自动写入家校沟通台账（短信仍保持预留桩，只记 note）
    if student:
        try:
            from app.services import guardian_service

            guardian_service.create_log(
                db,
                teacher_id=user.id,
                student_id=student.id,
                content_summary=(
                    f"请假审批（{safe_enum_val(leave.leave_type)}，{leave.start_date}~{leave.end_date}）："
                    f"{'通过' if leave.status == LeaveStatus.APPROVED else '未通过'}"
                    + (f"，原因：{leave.reject_reason}" if leave.status == LeaveStatus.REJECTED and leave.reject_reason else "")
                ),
                scene="leave",
                channel="note",
            )
        except Exception:
            logger.warning("请假家长台账生成失败 leave=%s", leave.id, exc_info=True)
    # 审批结果影响工作台「待请假」计数（待处理假条减少）与统计报表
    realtime_hub.publish(user.id, ["teacher-approval", "teacher-dashboard"])
    return {"message": f"已{req.action}"}


@router.post("/{leave_id}/return")
def confirm_return(leave_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    """学生销假：仅本人已通过的请假可确认返校，幂等。"""
    leave = db.query(LeaveRequest).filter(
        LeaveRequest.id == leave_id,
        LeaveRequest.student_id == user.id,
    ).first()
    if not leave:
        raise HTTPException(status_code=404, detail="请假申请不存在")
    if leave.status != LeaveStatus.APPROVED:
        raise HTTPException(status_code=400, detail="仅审批通过的请假可以销假")
    if not leave.return_confirmed:
        leave.return_confirmed = True
        leave.return_confirmed_at = datetime.now()
        db.commit()
        if leave.tutor_id:
            from app.models.notification import NotificationType
            from app.services.notification_service import send_notification

            send_notification(
                db,
                user_id=leave.tutor_id,
                title="学生已销假",
                content=f"{user.name} 已确认返校（{leave.start_date}~{leave.end_date}）。",
                notification_type=NotificationType.LEAVE,
                link="/teacher/approval",
                related_id=leave.id,
                sender_id=user.id,
            )
    return {"message": "已销假", "return_confirmed": True}


@router.get("/all", response_model=list[LeaveRequestOut])
def list_all_requests(
    status: str | None = None,
    student_id: int | None = Query(None, description="按学生过滤，闭环用"),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    query = db.query(LeaveRequest)
    if user.role != UserRole.ADMIN:
        student_ids = [s.id for s in db.query(User).filter(User.tutor_id == user.id).all()]
        if student_ids:
            query = query.filter(LeaveRequest.student_id.in_(student_ids))
        else:
            query = query.filter(False)
    if status:
        query = query.filter(LeaveRequest.status == status)
    if student_id is not None:
        query = query.filter(LeaveRequest.student_id == student_id)
    requests = query.order_by(LeaveRequest.created_at.desc()).all()
    result = []
    for r in requests:
        student = db.query(User).filter(User.id == r.student_id).first()
        result.append(_to_out(r, student.name if student else ""))
    return result


@router.get("/stats", response_model=LeaveStats)
def leave_stats(user: User = Depends(require_role(UserRole.ADMIN)), db: Session = Depends(get_db)):
    """请假统计报表：按类型 / 按班级聚合，供审批页统计 Tab 使用。"""
    query = db.query(LeaveRequest)
    students = db.query(User)
    if user.role != UserRole.ADMIN:
        students = students.filter(User.tutor_id == user.id)
    student_map = {s.id: s for s in students.all()}
    if user.role != UserRole.ADMIN:
        if student_map:
            query = query.filter(LeaveRequest.student_id.in_(list(student_map.keys())))
        else:
            query = query.filter(False)

    requests = query.all()
    type_labels = {
        "competition": "竞赛", "sick": "病假", "personal": "事假", "other": "其他",
    }
    by_type: dict[str, LeaveStatsItem] = {}
    by_class: dict[str, LeaveStatsItem] = {}
    stats = LeaveStats()

    for r in requests:
        status = safe_enum_val(r.status)
        ltype = safe_enum_val(r.leave_type)
        stats.total += 1
        if status == "approved":
            stats.approved += 1
        elif status == "rejected":
            stats.rejected += 1
        else:
            stats.pending += 1

        tkey = ltype or "other"
        by_type.setdefault(tkey, LeaveStatsItem(key=tkey, label=type_labels.get(tkey, "其他")))
        _bump(by_type[tkey], status)

        student = student_map.get(r.student_id)
        ckey = (student.class_name if student and student.class_name else "未分班")
        by_class.setdefault(ckey, LeaveStatsItem(key=ckey, label=ckey))
        _bump(by_class[ckey], status)

    stats.by_type = sorted(by_type.values(), key=lambda x: x.total, reverse=True)
    stats.by_class = sorted(by_class.values(), key=lambda x: x.total, reverse=True)
    return stats


def _bump(item: LeaveStatsItem, status: str) -> None:
    item.total += 1
    if status == "approved":
        item.approved += 1
    elif status == "rejected":
        item.rejected += 1
    else:
        item.pending += 1


@router.get("/{leave_id}/suggest")
def suggest_leave(
    leave_id: int,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """请假审批建议：本地规则引擎，返回评分、通过/复核/驳回建议与理由。"""
    leave = db.query(LeaveRequest).filter(LeaveRequest.id == leave_id).first()
    if not leave:
        raise HTTPException(status_code=404, detail="请假申请不存在")
    student = db.query(User).filter(User.id == leave.student_id).first()
    if user.role != UserRole.ADMIN and (not student or student.tutor_id != user.id):
        raise HTTPException(status_code=403, detail="无权查看该请假建议")
    return build_leave_suggestion(db, leave, student)


@router.get("/{id}/analyze")
async def analyze_leave(id: int, user: User = Depends(require_role(UserRole.ADMIN)), db: Session = Depends(get_db)):
    leave = db.query(LeaveRequest).filter(LeaveRequest.id == id).first()
    if not leave:
        raise HTTPException(status_code=404, detail="请假申请不存在")
    student = db.query(User).filter(User.id == leave.student_id).first()
    # 归属校验：教师只能分析名下学生的请假
    if user.role != UserRole.ADMIN and (not student or student.tutor_id != user.id):
        raise HTTPException(status_code=403, detail="无权分析该请假申请")
    prompt = build_leave_analysis_prompt(
        student_name=student.name if student else "未知",
        leave_type=safe_enum_val(leave.leave_type),
        start_date=leave.start_date,
        end_date=leave.end_date,
        reason=leave.reason,
    )
    try:
        config = _get_llm_config()
        resp = await _get_client().chat.completions.create(
            model=config['model'], messages=[{"role": "user", "content": prompt}],
            temperature=0.3, max_tokens=300,
        )
        content = resp.choices[0].message.content or ""
        logger.info("[AI分析原始返回] leave_id=%d, content=%s", id, content[:300])
        # 去除 markdown 代码块包裹
        import re
        cleaned = re.sub(r"```(?:json)?\s*", "", content).strip().rstrip("`")
        try:
            result = json.loads(cleaned)
            # 确保 reason 不为空
            if not result.get("reason"):
                result["reason"] = content[:200] if content else "AI 已给出审批建议"
            logger.info("[AI分析解析结果] leave_id=%d, result=%s", id, result)
            return result
        except json.JSONDecodeError:
            logger.warning("[AI分析JSON解析失败] leave_id=%d, cleaned=%s", id, cleaned[:200])
            return {"suggestion": "approve", "reason": content[:200] if content else "AI 分析暂时不可用"}
    except Exception as e:
        return {"suggestion": "approve", "reason": "AI分析暂时不可用，请自行判断"}
