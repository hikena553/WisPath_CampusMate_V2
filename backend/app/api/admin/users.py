from fastapi import APIRouter, Depends, HTTPException, UploadFile, File, Query, Body
from fastapi.responses import Response
from pydantic import BaseModel
from sqlalchemy.orm import Session
from sqlalchemy import func
from urllib.parse import quote
from datetime import datetime

from app.core.database import get_db
from app.core.deps import require_role
from app.core.security import hash_password, generate_random_password
from app.models.announcement import UrgencyLevel
from app.models.notification import NotificationType
from app.models.password_reset import PasswordResetRequest, PasswordResetStatus
from app.models.user import User, UserRole
from app.models.crisis import AIDialogSummary
from app.models.academic import ClassGroup, Major, College
from app.schemas.admin import (
    TeacherCreate, TeacherOut, TeacherCreatedOut,
    StudentBriefOut, StudentUpdate, ImportResult,
)
from app.services.import_export_service import DEFAULT_PASSWORD, export_users, import_users
from app.services.notification_service import send_notification
from app.services.scoring import calc_radar_score
from app.api.admin.common import PaginatedResponse

router = APIRouter(tags=["admin"])

# ========== 教师管理（教师端已下线，相关接口移除） ==========


@router.get("/students", response_model=PaginatedResponse, summary="获取学生列表", description="分页获取学生列表，支持按学号、姓名、学院、班级筛选")
def list_students(
    search: str | None = Query(None, description="搜索学号或姓名"),
    college: str | None = Query(None, description="学院筛选"),
    class_name: str | None = Query(None, description="班级筛选"),
    page: int = Query(1, ge=1, description="页码"),
    page_size: int = Query(50, ge=1, le=200, description="每页条数"),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """获取学生列表（分页）"""
    query = db.query(User).filter(User.role == UserRole.STUDENT)
    if search:
        from app.services.knowledge_service import _escape_like
        safe = _escape_like(search)
        like = f"%{safe}%"
        query = query.filter(User.name.like(like, escape="\\") | User.username.like(like, escape="\\"))
    if college:
        from app.services.knowledge_service import _escape_like
        safe_college = _escape_like(college)
        query = query.filter(User.college.like(f"%{safe_college}%", escape="\\"))
    if class_name:
        query = query.filter(User.class_name == class_name)

    total = query.count()
    total_pages = (total + page_size - 1) // page_size
    start = (page - 1) * page_size
    students = query.offset(start).limit(page_size).all()

    # #10 批量查询：一次获取本页所有学生的最新危机记录
    student_ids = [s.id for s in students]
    latest_crisis_map: dict[int, str] = {}
    if student_ids:
        from sqlalchemy import func as sa_func
        crisis_sub = (
            db.query(
                AIDialogSummary.student_id,
                AIDialogSummary.level,
                sa_func.row_number().over(
                    partition_by=AIDialogSummary.student_id,
                    order_by=AIDialogSummary.created_at.desc()
                ).label("rn")
            )
            .filter(AIDialogSummary.student_id.in_(student_ids))
            .subquery()
        )
        crisis_rows = db.query(crisis_sub).filter(crisis_sub.c.rn == 1).all()
        latest_crisis_map = {r.student_id: r.level.value for r in crisis_rows}

    result = []
    for s in students:
        score = calc_radar_score(db, s.id, s)
        result.append(StudentBriefOut(
            id=s.id, username=s.username, name=s.name,
            college=s.college, department=s.department, major_id=s.major_id,
            grade=s.grade, education=s.education,
            class_name=s.class_name, avatar=s.avatar,
            score=score,
            crisis_level=latest_crisis_map.get(s.id),
            is_active=bool(getattr(s, "is_active", True)),
            last_active_at=getattr(s, "last_active_at", None),
        ))

    return PaginatedResponse(
        items=result,
        total=total,
        page=page,
        page_size=page_size,
        total_pages=total_pages,
    )


@router.get("/students/stats")
def student_stats(
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    total = db.query(User).filter(User.role == UserRole.STUDENT).count()

    college_rows = db.query(User.college, func.count(User.id)).filter(
        User.role == UserRole.STUDENT, User.college.isnot(None)
    ).group_by(User.college).all()
    college_stats = [{"college": c, "count": n} for c, n in college_rows]

    crisis_sub = db.query(
        AIDialogSummary.student_id,
        AIDialogSummary.level,
        func.row_number().over(
            partition_by=AIDialogSummary.student_id,
            order_by=AIDialogSummary.created_at.desc()
        ).label("rn")
    ).subquery()

    crisis_counts = db.query(crisis_sub.c.level, func.count(crisis_sub.c.student_id)).filter(
        crisis_sub.c.rn == 1
    ).group_by(crisis_sub.c.level).all()
    crisis_stats = [{"level": level.value, "count": n} for level, n in crisis_counts]

    no_crisis = total - sum(n for _, n in crisis_counts)
    if no_crisis > 0:
        crisis_stats.append({"level": "none", "count": no_crisis})

    return {"total": total, "college_stats": college_stats, "crisis_stats": crisis_stats}


@router.get("/students/{student_id}")
def get_student_detail(
    student_id: int,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """管理端学生详情：基础资料 + 最新画像 + 雷达分。"""
    from app.services.student_profile_engine import get_latest_profile

    student = db.query(User).filter(User.id == student_id, User.role == UserRole.STUDENT).first()
    if not student:
        raise HTTPException(status_code=404, detail="学生不存在")
    profile = get_latest_profile(db, student_id)
    return {
        "id": student.id,
        "username": student.username,
        "name": student.name,
        "college": student.college,
        "department": student.department,
        "class_name": student.class_name,
        "class_group_id": student.class_group_id,
        "gender": student.gender,
        "age": student.age,
        "phone": student.phone,
        "qq": student.qq,
        "hometown": student.hometown,
        "political_status": student.political_status,
        "avatar": student.avatar,
        "tutor_id": student.tutor_id,
        "skills_json": student.skills_json,
        "score": calc_radar_score(db, student_id),
        "profile": None if not profile else {
            "snapshot_date": str(profile.snapshot_date),
            "academic_score": profile.academic_score,
            "psychological_risk": profile.psychological_risk,
            "engagement_score": profile.engagement_score,
            "growth_score": profile.growth_score,
            "overall_risk": profile.overall_risk,
            "behavioral_patterns": profile.behavioral_patterns or {},
            "key_insights": profile.key_insights or [],
        },
    }


class UserStatusIn(BaseModel):
    is_active: bool


@router.put("/users/{user_id}/status")
def set_user_status(
    user_id: int,
    body: UserStatusIn,
    admin: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """启用/禁用账号：禁用后 get_current_user 会拒绝该账号。"""
    target = db.query(User).filter(User.id == user_id).first()
    if not target:
        raise HTTPException(status_code=404, detail="用户不存在")
    if target.id == admin.id:
        raise HTTPException(status_code=400, detail="不能禁用当前登录的管理员账号")
    target.is_active = body.is_active
    db.commit()
    return {"id": target.id, "is_active": bool(target.is_active)}


@router.put("/students/{student_id}", response_model=StudentBriefOut)
def update_student(
    student_id: int,
    data: StudentUpdate,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    student = db.query(User).filter(User.id == student_id, User.role == UserRole.STUDENT).first()
    if not student:
        raise HTTPException(status_code=404, detail="学生不存在")

    payload = data.model_dump(exclude_unset=True)
    if payload.get("class_group_id"):
        cg = db.query(ClassGroup).filter(ClassGroup.id == payload["class_group_id"]).first()
        if not cg:
            raise HTTPException(status_code=404, detail="班级不存在")
        major = db.query(Major).filter(Major.id == cg.major_id).first()
        college = db.query(College).filter(College.id == major.college_id).first() if major else None
        student.class_group_id = cg.id
        student.class_name = cg.name
        student.major_id = cg.major_id
        student.grade = str(cg.grade)
        if major:
            student.department = major.name
        if college:
            student.college = college.name
    derived_keys = {"class_group_id"}
    if payload.get("class_group_id"):
        derived_keys.update({"college", "class_name", "major_id", "department", "grade"})
    for key, val in payload.items():
        if key in derived_keys or val is None:
            continue
        setattr(student, key, val)

    db.commit()
    db.refresh(student)

    score = calc_radar_score(db, student.id, student)
    latest_crisis = db.query(AIDialogSummary).filter(
        AIDialogSummary.student_id == student.id
    ).order_by(AIDialogSummary.created_at.desc()).first()

    return StudentBriefOut(
        id=student.id, username=student.username, name=student.name,
        college=student.college, department=student.department, major_id=student.major_id,
        grade=student.grade, education=student.education,
        class_name=student.class_name, class_group_id=student.class_group_id, avatar=student.avatar,
        score=score,
        crisis_level=latest_crisis.level.value if latest_crisis else None,
        is_active=bool(getattr(student, "is_active", True)),
        last_active_at=getattr(student, "last_active_at", None),
    )


# ========== 密码管理 ==========

@router.post("/reset-password/{user_id}")
def reset_password(
    user_id: int,
    current_user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    target = db.query(User).filter(User.id == user_id).first()
    if not target:
        raise HTTPException(status_code=404, detail="用户不存在")

    # 该账号若有待处理的忘记密码申请：重置为统一初始密码，同时闭环申请并通知申请人，
    # 使「顶栏消息 → 学生/教师管理重置」这条链路一次完成，不再需要单独的审核页。
    pending_requests = (
        db.query(PasswordResetRequest)
        .filter(
            PasswordResetRequest.user_id == target.id,
            PasswordResetRequest.status == PasswordResetStatus.PENDING,
        )
        .order_by(PasswordResetRequest.created_at.desc())
        .all()
    )
    pending = pending_requests[0] if pending_requests else None
    new_password = DEFAULT_PASSWORD if pending else generate_random_password()
    target.password_hash = hash_password(new_password)
    target.password_changed = False

    if pending:
        handled_at = datetime.now()
        # 同一账号可能存在多条重复申请，一并闭环，避免顶栏红点残留
        for item in pending_requests:
            item.status = PasswordResetStatus.RESET
            item.handled_by = current_user.id
            item.handled_at = handled_at
        db.commit()
        send_notification(
            db,
            target.id,
            title="密码已重置",
            content=f"管理员已通过你的密码重置申请，账号密码已恢复为初始密码 {new_password}，请登录后立即修改。",
            notification_type=NotificationType.SYSTEM,
            link="/login",
            related_id=pending.id,
            sender_id=current_user.id,
            level=UrgencyLevel.IMPORTANT,
        )
    else:
        db.commit()

    return {
        "message": f"已重置 {target.name} 的密码",
        "initial_password": new_password,
        "hint": "初始密码仅在本次响应中返回，请管理员线下转交，用户首次登录后强制修改",
    }


# ========== 数据导入导出 ==========


# ========== 课程管理 ==========

@router.get("/export")
def export_data(
    role: str = Query("student", description="仅支持 student"),
    current_user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    if role != "student":
        raise HTTPException(status_code=400, detail="教师端已下线，仅支持导出学生数据")

    data = export_users(db, UserRole.STUDENT)

    filename = "学生数据.xlsx"
    # 使用 RFC 5987 编码处理中文文件名
    encoded_filename = quote(filename)
    return Response(
        content=data,
        media_type="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{encoded_filename}"},
    )


@router.post("/import", response_model=ImportResult)
async def import_data(
    role: str = Query("student", description="仅支持 student"),
    file: UploadFile = File(...),
    current_user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    if role != "student":
        raise HTTPException(status_code=400, detail="教师端已下线，仅支持导入学生数据")

    if not file.filename.endswith((".xlsx", ".xls")):
        raise HTTPException(status_code=400, detail="仅支持 Excel 文件")

    content = await file.read()
    result = import_users(db, UserRole.STUDENT, content)
    return ImportResult(**result)
