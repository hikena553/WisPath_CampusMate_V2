import logging
import os
import uuid
from pathlib import Path
from datetime import datetime, date, timezone

from fastapi import APIRouter, Depends, HTTPException, UploadFile, File, Form, Query
from sqlalchemy.orm import Session
from sqlalchemy import func as safunc, select, or_, and_

from app.core.database import get_db
from app.core.deps import get_current_user
from app.models.user import User, UserRole
from app.models.academic import ClassGroup
from app.models.announcement import TeacherAnnouncement, AnnouncementRead, UrgencyLevel, TeacherSchedule
from app.models.notification import Notification, NotificationType
from app.schemas.announcement import (
    AnnouncementOut,
    AnnouncementPageOut,
    AnnouncementReachItem,
    AnnouncementReachOut,
    UnreadCountOut,
    ScheduleOut,
    ScheduleCreate,
    ScheduleUpdate,
    TeacherClassOption,
)
from app.services.notification_service import (
    STUDENT_NOTIFICATION_DOMAIN,
    send_batch_notifications,
)
from app.services.realtime import hub
from app.utils.enum_helpers import safe_enum_val

logger = logging.getLogger(__name__)

router = APIRouter(tags=["announcement"])
UPLOAD_DIR = Path(__file__).resolve().parent.parent.parent / "uploads" / "announcements"


def _admin_ids_subquery():
    """管理员账号 id 子查询：教师端下线后，管理员公告对全体学生可见。"""
    return select(User.id).where(User.role == UserRole.ADMIN)


def _student_visible_filter(user: User):
    """学生可见公告：原辅导员公告（迁移后 tutor_id=管理员）+ 任意管理员公告；已撤回不可见。"""
    conds = [TeacherAnnouncement.teacher_id.in_(_admin_ids_subquery())]
    if user.tutor_id:
        conds.append(TeacherAnnouncement.teacher_id == user.tutor_id)
    return and_(or_(*conds), TeacherAnnouncement.status == "published")


def _class_names(db: Session, ids: set[int]) -> dict[int, str]:
    """批量取班级名：班级字典表很小，但公告列表可能有多条，避免 N+1。"""
    ids = {i for i in ids if i}
    if not ids:
        return {}
    rows = db.query(ClassGroup.id, ClassGroup.name).filter(ClassGroup.id.in_(ids)).all()
    return {r[0]: r[1] for r in rows}


def _resolve_class_scope(db: Session, teacher_id: int, class_group_id: int | None) -> int | None:
    """校验并归一化发布目标班级。

    - None / 0 → None（发给名下全体学生）
    - 指定班级 → 必须是「该教师名下学生实际所属」的班级，否则 400。
      这一步不只是校验，也防止教师把公告定向投递到与自己无关的班级。
    """
    if not class_group_id:
        return None
    # 管理员可向任意班级发布；原教师归属校验保留给历史数据兼容
    is_admin = db.query(User.id).filter(
        User.id == teacher_id, User.role == UserRole.ADMIN
    ).first()
    if is_admin:
        if not db.query(ClassGroup.id).filter(ClassGroup.id == class_group_id).first():
            raise HTTPException(400, "所选班级不存在")
        return class_group_id
    owned = db.query(User.class_group_id).filter(
        User.role == UserRole.STUDENT,
        User.tutor_id == teacher_id,
        User.class_group_id == class_group_id,
    ).first()
    if not owned:
        raise HTTPException(400, "所选班级下没有你的学生，请重新选择")
    return class_group_id


def _target_student_ids(db: Session, teacher_id: int, class_group_id: int | None) -> list[int]:
    """按发布范围计算收件人：管理员=全体（可按班级），历史教师=名下学生。"""
    is_admin = db.query(User.id).filter(
        User.id == teacher_id, User.role == UserRole.ADMIN
    ).first()
    q = db.query(User.id).filter(User.role == UserRole.STUDENT)
    if not is_admin:
        q = q.filter(User.tutor_id == teacher_id)
    if class_group_id:
        q = q.filter(User.class_group_id == class_group_id)
    return [row[0] for row in q.all()]


def _announcement_notifications(db: Session, announcement_id: int):
    return db.query(Notification).filter(
        Notification.type == NotificationType.ANNOUNCEMENT,
        Notification.related_id == announcement_id,
    )


def _delete_announcement_notifications(db: Session, announcement_id: int) -> list[int]:
    """删除公告对应的站内通知，返回受影响学生 id 以便刷新红点。"""
    rows = _announcement_notifications(db, announcement_id).all()
    user_ids = [r.user_id for r in rows]
    if rows:
        _announcement_notifications(db, announcement_id).delete(synchronize_session=False)
        db.commit()
        hub.publish_many(user_ids, [STUDENT_NOTIFICATION_DOMAIN])
    return user_ids


def _send_announcement_notifications(
    db: Session, item: TeacherAnnouncement, actor_id: int
) -> None:
    """按公告范围发送站内通知；失败只记日志，不回滚公告。"""
    student_ids = _target_student_ids(db, actor_id, item.class_group_id)
    if not student_ids:
        return
    urgency = safe_enum_val(item.urgency)
    urgency_label = {"normal": "普通", "important": "重要", "urgent": "紧急"}.get(urgency, "普通")
    scope_label = ""
    if item.class_group_id:
        cname = _class_names(db, {item.class_group_id}).get(item.class_group_id)
        if cname:
            scope_label = f"·{cname}"
    try:
        send_batch_notifications(
            db,
            student_ids,
            title=f"[{urgency_label}公告{scope_label}] {item.title}",
            content=(item.content or "")[:200],
            notification_type=NotificationType.ANNOUNCEMENT,
            link="/student/campus?tab=notice",
            related_id=item.id,
            sender_id=actor_id,
            level=item.urgency,
        )
    except Exception:
        logger.exception("公告推送站内通知失败 announcement_id=%s", item.id)


def _read_stats(db: Session, announcements: list[TeacherAnnouncement]) -> dict[int, tuple[int, int, int]]:
    """批量计算公告阅读情况：{公告 id: (已读人数, 应读人数, 触达率%)}。

    应读人数按公告自己的投递范围算：全体公告=全体学生，班级公告=该班学生，
    历史教师公告=其名下学生。已读人数取 announcement_reads 去重学生数。
    """
    if not announcements:
        return {}
    ids = [a.id for a in announcements]
    read_rows = (
        db.query(
            AnnouncementRead.announcement_id,
            safunc.count(safunc.distinct(AnnouncementRead.student_id)),
        )
        .filter(AnnouncementRead.announcement_id.in_(ids))
        .group_by(AnnouncementRead.announcement_id)
        .all()
    )
    read_map = {int(row[0]): int(row[1]) for row in read_rows}

    admin_ids = {
        int(row[0]) for row in db.query(User.id).filter(User.role == UserRole.ADMIN).all()
    }
    total_students = int(
        db.query(safunc.count(User.id)).filter(User.role == UserRole.STUDENT).scalar() or 0
    )
    class_counts = {
        int(row[0]): int(row[1])
        for row in db.query(User.class_group_id, safunc.count(User.id))
        .filter(User.role == UserRole.STUDENT, User.class_group_id.isnot(None))
        .group_by(User.class_group_id)
        .all()
    }
    tutor_counts = {
        int(row[0]): int(row[1])
        for row in db.query(User.tutor_id, safunc.count(User.id))
        .filter(User.role == UserRole.STUDENT)
        .group_by(User.tutor_id)
        .all()
        if row[0] is not None
    }

    stats: dict[int, tuple[int, int, int]] = {}
    for a in announcements:
        if int(a.teacher_id) in admin_ids:
            target = class_counts.get(int(a.class_group_id), 0) if a.class_group_id else total_students
        elif a.class_group_id:
            target = int(
                db.query(safunc.count(User.id))
                .filter(
                    User.role == UserRole.STUDENT,
                    User.tutor_id == a.teacher_id,
                    User.class_group_id == a.class_group_id,
                )
                .scalar()
                or 0
            )
        else:
            target = tutor_counts.get(int(a.teacher_id), 0)
        read = read_map.get(a.id, 0)
        rate = min(round(read / target * 100), 100) if target else 0
        stats[a.id] = (int(read), int(target), int(rate))
    return stats


def _announcement_out(
    db: Session,
    item: TeacherAnnouncement,
    teacher_name: str | None = None,
) -> AnnouncementOut:
    """单条公告出参：自动补齐班级名、作者名与阅读统计。"""
    names = _class_names(db, {item.class_group_id})
    read, target, rate = _read_stats(db, [item]).get(item.id, (0, 0, 0))
    if teacher_name is None:
        teacher_name = db.query(User.name).filter(User.id == item.teacher_id).scalar() or ""
    return AnnouncementOut(
        id=item.id,
        teacher_id=item.teacher_id,
        teacher_name=teacher_name,
        title=item.title,
        content=item.content,
        urgency=safe_enum_val(item.urgency),
        attachment_url=item.attachment_url,
        class_group_id=item.class_group_id,
        class_name=names.get(item.class_group_id or 0, ""),
        status=getattr(item, "status", "published"),
        read_count=read,
        target_count=target,
        read_rate=rate,
        created_at=item.created_at,
    )


@router.get("/api/teacher/announcement-classes", response_model=list[TeacherClassOption])
def list_announcement_classes(
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """发布公告时可选的目标班级：只列该教师名下有学生的班级，并带上人数。

    教师通常带多个班的课，但「名下学生」是按 tutor_id 绑定的；这里用实际绑定关系
    反查班级，避免把全校班级都塞进下拉框。
    """
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    # 管理员可向全校任意班级发布；不再按 tutor_id 限定
    rows = (
        db.query(User.class_group_id, safunc.count(User.id))
        .filter(
            User.role == UserRole.STUDENT,
            User.class_group_id.isnot(None),
        )
        .group_by(User.class_group_id)
        .all()
    )
    if not rows:
        return []
    names = _class_names(db, {r[0] for r in rows})
    options = [
        TeacherClassOption(id=cid, name=names.get(cid, f"班级{cid}"), student_count=count)
        for cid, count in rows
    ]
    options.sort(key=lambda o: o.name)
    return options


@router.get("/api/teacher/announcements", response_model=list[AnnouncementOut])
def list_teacher_announcements(
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    items = db.query(TeacherAnnouncement).order_by(
        TeacherAnnouncement.created_at.desc()
    ).limit(50).all()
    names = _class_names(db, {a.class_group_id for a in items})
    author_ids = {a.teacher_id for a in items}
    author_names = {
        uid: name for uid, name in db.query(User.id, User.name).filter(User.id.in_(author_ids)).all()
    } if author_ids else {}
    stats = _read_stats(db, items)
    result = []
    for a in items:
        read, target, rate = stats.get(a.id, (0, 0, 0))
        result.append(AnnouncementOut(
            id=a.id, teacher_id=a.teacher_id, teacher_name=author_names.get(a.teacher_id, ""),
            title=a.title, content=a.content, urgency=safe_enum_val(a.urgency),
            attachment_url=a.attachment_url,
            class_group_id=a.class_group_id,
            class_name=names.get(a.class_group_id or 0, ""),
            status=getattr(a, "status", "published"),
            read_count=read,
            target_count=target,
            read_rate=rate,
            created_at=a.created_at,
        ))
    return result


@router.get("/api/teacher/announcements/page", response_model=AnnouncementPageOut)
def list_teacher_announcements_page(
    status: str | None = Query(None),
    page: int = Query(1, ge=1),
    page_size: int = Query(20, ge=1, le=100),
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    query = db.query(TeacherAnnouncement)
    if status in ("published", "withdrawn"):
        query = query.filter(TeacherAnnouncement.status == status)
    total = query.count()
    items = (
        query.order_by(TeacherAnnouncement.created_at.desc())
        .offset((page - 1) * page_size)
        .limit(page_size)
        .all()
    )
    counts = {"all": 0, "published": 0, "withdrawn": 0}
    for row in db.query(TeacherAnnouncement.status, safunc.count(TeacherAnnouncement.id)).group_by(
        TeacherAnnouncement.status
    ).all():
        counts[str(row[0])] = int(row[1])
        counts["all"] += int(row[1])
    author_ids = {a.teacher_id for a in items}
    author_names = {
        uid: name for uid, name in db.query(User.id, User.name).filter(User.id.in_(author_ids)).all()
    } if author_ids else {}
    out = []
    for a in items:
        item = _announcement_out(db, a, author_names.get(a.teacher_id, ""))
        out.append(item)
    return AnnouncementPageOut(
        items=out,
        total=total,
        page=page,
        page_size=page_size,
        counts=counts,
    )


@router.post("/api/teacher/announcements", response_model=AnnouncementOut)
async def create_announcement(
    title: str = Form(...),
    content: str = Form(...),
    urgency: str = Form("normal"),
    class_group_id: int | None = Form(None),
    file: UploadFile | None = None,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    if urgency not in ("normal", "important", "urgent"):
        urgency = "normal"
    # 发布目标班级：None/0 = 名下全体学生；指定时必须是自己名下有学生的班级
    target_class = _resolve_class_scope(db, user.id, class_group_id)
    attachment_url = None
    if file:
        os.makedirs(UPLOAD_DIR, exist_ok=True)
        ext = Path(file.filename).suffix.lower() if file.filename else ""
        save_name = f"{uuid.uuid4().hex}{ext}"
        save_path = UPLOAD_DIR / save_name
        content_bytes = await file.read()
        with open(save_path, "wb") as f:
            f.write(content_bytes)
        attachment_url = f"/api/files/announcements/{save_name}"
    item = TeacherAnnouncement(
        teacher_id=user.id, title=title, content=content,
        urgency=UrgencyLevel(urgency), attachment_url=attachment_url,
        class_group_id=target_class,
    )
    db.add(item)
    db.commit()
    db.refresh(item)

    _send_announcement_notifications(db, item, user.id)
    return _announcement_out(db, item, user.name)


@router.put("/api/teacher/announcements/{announcement_id}", response_model=AnnouncementOut)
async def update_announcement(
    announcement_id: int,
    title: str = Form(...),
    content: str = Form(...),
    urgency: str = Form("normal"),
    class_group_id: int | None = Form(None),
    file: UploadFile | None = File(None),
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """编辑已发布/已撤回公告：标题、正文、紧急程度、范围，可选替换附件。"""
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    item = db.query(TeacherAnnouncement).filter(
        TeacherAnnouncement.id == announcement_id
    ).first()
    if not item:
        raise HTTPException(404, "公告不存在")
    if not title.strip() or not content.strip():
        raise HTTPException(400, "公告标题和内容不能为空")
    if urgency not in ("normal", "important", "urgent"):
        urgency = "normal"
    target_class = _resolve_class_scope(db, user.id, class_group_id)

    item.title = title.strip()
    item.content = content.strip()
    item.urgency = UrgencyLevel(urgency)
    item.class_group_id = target_class
    if file:
        os.makedirs(UPLOAD_DIR, exist_ok=True)
        ext = Path(file.filename).suffix.lower() if file.filename else ""
        save_name = f"{uuid.uuid4().hex}{ext}"
        save_path = UPLOAD_DIR / save_name
        content_bytes = await file.read()
        with open(save_path, "wb") as f:
            f.write(content_bytes)
        item.attachment_url = f"/api/files/announcements/{save_name}"

    db.commit()
    db.refresh(item)
    _delete_announcement_notifications(db, item.id)
    if getattr(item, "status", "published") == "published":
        _send_announcement_notifications(db, item, user.id)
    return _announcement_out(db, item, user.name)


@router.post("/api/teacher/announcements/{announcement_id}/withdraw", response_model=AnnouncementOut)
def withdraw_announcement(
    announcement_id: int,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """撤回公告：学生端立即不可见，但保留记录与阅读统计，可重新发布。"""
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    item = db.query(TeacherAnnouncement).filter(
        TeacherAnnouncement.id == announcement_id
    ).first()
    if not item:
        raise HTTPException(404, "公告不存在")
    item.status = "withdrawn"
    db.commit()
    db.refresh(item)
    _delete_announcement_notifications(db, item.id)
    return _announcement_out(db, item, user.name)


@router.post("/api/teacher/announcements/{announcement_id}/republish", response_model=AnnouncementOut)
def republish_announcement(
    announcement_id: int,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """重新发布已撤回公告：恢复学生端可见。"""
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    item = db.query(TeacherAnnouncement).filter(
        TeacherAnnouncement.id == announcement_id
    ).first()
    if not item:
        raise HTTPException(404, "公告不存在")
    item.status = "published"
    db.commit()
    db.refresh(item)
    _delete_announcement_notifications(db, item.id)
    _send_announcement_notifications(db, item, user.id)
    return _announcement_out(db, item, user.name)


@router.get("/api/teacher/announcements/reach", response_model=AnnouncementReachOut)
def announcement_reach(
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """公告触达回执：基于 AnnouncementRead 真实统计「已读 / 应读 / 触达率」。

    此前页面里的触达率是按紧急程度估算的假数据，这里改为真实口径：
    应读 = 名下学生数；已读 = announcement_reads 中该公告的去重学生数。
    """
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    items = db.query(TeacherAnnouncement).order_by(
        TeacherAnnouncement.created_at.desc()
    ).limit(50).all()

    stats = _read_stats(db, items)
    out_items: list[AnnouncementReachItem] = []
    for a in items:
        read, target, rate = stats.get(a.id, (0, 0, 0))
        out_items.append(AnnouncementReachItem(
            announcement_id=a.id,
            title=a.title,
            urgency=safe_enum_val(a.urgency),
            total=target,
            read=read,
            rate=rate,
        ))
    # 汇总按「各公告自己的应读」求和，避免把不同范围的公告混算导致 >100%
    sum_total = sum(i.total for i in out_items)
    sum_read = sum(i.read for i in out_items)
    return AnnouncementReachOut(
        items=out_items,
        total=sum_total,
        read=sum_read,
        rate=round(sum_read / sum_total * 100) if sum_total else 0,
    )


@router.post("/api/teacher/announcements/remind")
def remind_unread_announcements(
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """对最近公告中仍未读的学生补发站内提醒（真实写入通知，不是前端假提示）。"""
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    items = db.query(TeacherAnnouncement).filter(
        TeacherAnnouncement.status == "published"
    ).order_by(
        TeacherAnnouncement.created_at.desc()
    ).limit(50).all()
    if not items:
        return {"ok": True, "reminded": 0}

    # 每条公告只提醒它自己范围内的学生：定向到某班的公告不该打扰其他班
    scope_cache: dict[int | None, list[int]] = {}

    def scope_of(cid: int | None) -> list[int]:
        if cid not in scope_cache:
            scope_cache[cid] = _target_student_ids(db, user.id, cid)
        return scope_cache[cid]

    reminded = 0
    for a in items:
        target_ids = scope_of(a.class_group_id)
        if not target_ids:
            continue
        read_ids = {
            row[0] for row in db.query(AnnouncementRead.student_id).filter(
                AnnouncementRead.announcement_id == a.id
            ).all()
        }
        unread_ids = [sid for sid in target_ids if sid not in read_ids]
        if not unread_ids:
            continue
        try:
            send_batch_notifications(
                db,
                unread_ids,
                title=f"【提醒】{a.title}",
                content=(a.content or "")[:200],
                notification_type=NotificationType.ANNOUNCEMENT,
                link="/student/campus?tab=notice",
                related_id=a.id,
                sender_id=user.id,
                level=a.urgency,
            )
            reminded += len(unread_ids)
        except Exception:
            logger.exception("补发公告提醒失败 announcement_id=%s", a.id)
    return {"ok": True, "reminded": reminded}


@router.delete("/api/teacher/announcements/{announcement_id}")
def delete_announcement(
    announcement_id: int,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    item = db.query(TeacherAnnouncement).filter(
        TeacherAnnouncement.id == announcement_id,
    ).first()
    if not item:
        raise HTTPException(404, "公告不存在")
    _delete_announcement_notifications(db, announcement_id)
    db.query(AnnouncementRead).filter(AnnouncementRead.announcement_id == announcement_id).delete()
    db.delete(item)
    db.commit()
    return {"ok": True}


@router.get("/api/student/announcements", response_model=list[AnnouncementOut])
def list_student_announcements(
    unread_only: bool = Query(False),
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.STUDENT:
        raise HTTPException(403)
    tutor = db.query(User).filter(User.id == user.tutor_id).first() if user.tutor_id else None
    tutor_name = tutor.name if tutor else "管理员"
    query = db.query(TeacherAnnouncement).filter(_student_visible_filter(user))
    # 定向公告只给目标班学生看：class_group_id 为空的（全体公告）所有人可见；
    # 有班级的必须匹配学生自己所在班，否则该公告只是发给了别的班。
    if user.class_group_id:
        query = query.filter(
            or_(
                TeacherAnnouncement.class_group_id.is_(None),
                TeacherAnnouncement.class_group_id == user.class_group_id,
            )
        )
    else:
        query = query.filter(TeacherAnnouncement.class_group_id.is_(None))
    if unread_only:
        read_ids = select(AnnouncementRead.announcement_id).where(
            AnnouncementRead.student_id == user.id
        )
        query = query.filter(~TeacherAnnouncement.id.in_(read_ids))
    items = query.order_by(TeacherAnnouncement.created_at.desc()).all()
    names = _class_names(db, {a.class_group_id for a in items})
    read_ids = {
        row[0] for row in db.query(AnnouncementRead.announcement_id).filter(
            AnnouncementRead.student_id == user.id
        ).all()
    }
    result = []
    for a in items:
        result.append(AnnouncementOut(
            id=a.id, teacher_id=a.teacher_id, teacher_name=tutor_name,
            title=a.title, content=a.content,
            urgency=safe_enum_val(a.urgency),
            attachment_url=a.attachment_url,
            class_group_id=a.class_group_id,
            class_name=names.get(a.class_group_id or 0, ""),
            is_read=a.id in read_ids,
            created_at=a.created_at,
        ))
    return result


@router.get("/api/student/announcements/unread-count", response_model=UnreadCountOut)
def unread_count(
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.STUDENT:
        raise HTTPException(403)
    read_ids = select(AnnouncementRead.announcement_id).where(
        AnnouncementRead.student_id == user.id
    )
    # 与列表一致：只统计发给全体或自己所在班的公告，否则红点会多于列表条数
    if user.class_group_id:
        scope_filter = or_(
            TeacherAnnouncement.class_group_id.is_(None),
            TeacherAnnouncement.class_group_id == user.class_group_id,
        )
    else:
        scope_filter = TeacherAnnouncement.class_group_id.is_(None)
    count = db.query(TeacherAnnouncement).filter(
        _student_visible_filter(user),
        scope_filter,
        ~TeacherAnnouncement.id.in_(read_ids),
    ).count()
    return UnreadCountOut(count=count)


@router.post("/api/student/announcements/{announcement_id}/read")
def mark_read(
    announcement_id: int,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.STUDENT:
        raise HTTPException(403)
    # 只能标记「确实发给自己」的公告：否则会把别的班公告也计入该生的已读，
    # 让教师端触达率虚高。范围口径与列表/未读数保持一致。
    ann = db.query(TeacherAnnouncement).filter(
        TeacherAnnouncement.id == announcement_id,
        _student_visible_filter(user),
    ).first()
    if not ann:
        raise HTTPException(404, "公告不存在")
    if ann.class_group_id and ann.class_group_id != user.class_group_id:
        raise HTTPException(403, "无权查看该公告")
    existing = db.query(AnnouncementRead).filter(
        AnnouncementRead.student_id == user.id,
        AnnouncementRead.announcement_id == announcement_id,
    ).first()
    if not existing:
        db.add(AnnouncementRead(student_id=user.id, announcement_id=announcement_id))
        db.commit()
    return {"ok": True}


# ── Teacher Schedule endpoints ──

def _schedule_out(i: TeacherSchedule) -> ScheduleOut:
    return ScheduleOut(
        id=i.id, date=str(i.date), content=i.content,
        urgency=safe_enum_val(i.urgency),
        completed=bool(i.completed),
        completed_at=i.completed_at,
    )


def _schedule_sort_key(i: TeacherSchedule, today: date) -> tuple:
    """排序规则与完成状态完全解耦，保证勾选完成前后卡片位置稳定：
    - 紧急任务（无论是否完成）置顶，同一优先级内按日期升序；
    - 按日期升序自然把逾期（日期较早）的任务排到前面。
    """
    urgent = safe_enum_val(i.urgency) == "urgent"
    return (
        0 if urgent else 1,
        i.date,
    )


@router.get("/api/teacher/schedules/overdue", response_model=list[ScheduleOut])
def list_overdue_schedules(
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """逾期未完成任务提醒：所有已过期且未完成的任务，紧急优先、按日期升序。"""
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    today = date.today()
    items = db.query(TeacherSchedule).filter(
        TeacherSchedule.teacher_id == user.id,
        TeacherSchedule.date < today,
        TeacherSchedule.completed.is_(False),
    ).all()
    items.sort(key=lambda i: (0 if safe_enum_val(i.urgency) == "urgent" else 1, i.date))
    return [_schedule_out(i) for i in items]


@router.get("/api/teacher/schedules", response_model=list[ScheduleOut])
def list_schedules(
    year: int = Query(...),
    month: int = Query(...),
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    items = db.query(TeacherSchedule).filter(
        TeacherSchedule.teacher_id == user.id,
        safunc.extract("year", TeacherSchedule.date) == year,
        safunc.extract("month", TeacherSchedule.date) == month,
    ).all()
    today = date.today()
    items.sort(key=lambda i: _schedule_sort_key(i, today))
    return [_schedule_out(i) for i in items]


@router.post("/api/teacher/schedules", response_model=ScheduleOut)
def create_schedule(
    body: ScheduleCreate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    try:
        d = date.fromisoformat(body.date)
    except ValueError:
        raise HTTPException(400, "日期格式错误")
    urgency = body.urgency if body.urgency in ("normal", "important", "urgent") else "normal"
    item = TeacherSchedule(teacher_id=user.id, date=d, content=body.content, urgency=UrgencyLevel(urgency))
    db.add(item)
    db.commit()
    db.refresh(item)
    return _schedule_out(item)


@router.patch("/api/teacher/schedules/{schedule_id}", response_model=ScheduleOut)
def update_schedule_status(
    schedule_id: int,
    body: ScheduleUpdate,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """标记任务完成/取消完成。完成时记录 completed_at，取消完成时清空。"""
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    item = db.query(TeacherSchedule).filter(
        TeacherSchedule.id == schedule_id,
        TeacherSchedule.teacher_id == user.id,
    ).first()
    if not item:
        raise HTTPException(404, "日程不存在")
    item.completed = body.completed
    item.completed_at = datetime.now(timezone.utc) if body.completed else None
    db.commit()
    db.refresh(item)
    return _schedule_out(item)


@router.delete("/api/teacher/schedules/{schedule_id}")
def delete_schedule(
    schedule_id: int,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    if user.role != UserRole.ADMIN:
        raise HTTPException(403)
    item = db.query(TeacherSchedule).filter(
        TeacherSchedule.id == schedule_id,
        TeacherSchedule.teacher_id == user.id,
    ).first()
    if not item:
        raise HTTPException(404, "日程不存在")
    db.delete(item)
    db.commit()
    return {"ok": True}
