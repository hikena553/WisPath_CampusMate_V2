"""反馈模块业务逻辑：列表/详情/提交/回复，屏蔽 ORM 细节，供 API 层调用。"""
import re
import sys
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from typing import Optional

try:
    import jieba
except ModuleNotFoundError:  # pragma: no cover
    # 环境未安装 jieba 时，回退加载项目 vendor_packages 目录内置的同版本副本
    sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "vendor_packages"))
    import jieba
from fastapi import HTTPException
from sqlalchemy import desc, func, or_
from sqlalchemy.orm import Session

from app.models.feedback import Feedback, FeedbackType, FeedbackStatus
from app.models.notification import NotificationType
from app.models.user import User, UserRole
from app.schemas.feedback import FeedbackCreate, FeedbackOut, FeedbackPageOut, FeedbackReply, FeedbackWordOut
from app.services.notification_service import send_notification

_DT_FMT = "%Y-%m-%d %H:%M:%S"

# 词云停用词：常见虚词/口语词，过滤后保留高信息量关键词
_STOPWORDS = {
    "的", "了", "和", "是", "在", "我", "你", "他", "她", "它", "我们", "你们", "他们",
    "有", "就", "不", "都", "也", "很", "吗", "啊", "呢", "吧", "个", "这", "那",
    "等", "与", "及", "或", "从", "去", "为", "之", "对", "到", "中", "上", "下",
    "一个", "没有", "可以", "希望", "觉得", "感觉",
}


def _fmt(dt: Optional[datetime]) -> str:
    return dt.strftime(_DT_FMT) if dt else ""


def _to_out(f: Feedback, user_name: Optional[str], replier_name: Optional[str]) -> FeedbackOut:
    return FeedbackOut(
        id=f.id,
        user_id=f.user_id,
        user_name=user_name,
        type=f.type.value if f.type else "other",
        title=f.title,
        content=f.content,
        contact=f.contact,
        status=f.status.value if f.status else "pending",
        reply=f.reply,
        replied_by=f.replied_by,
        replier_name=replier_name,
        replied_at=_fmt(f.replied_at),
        created_at=_fmt(f.created_at),
    )


def _resolve_names(db: Session, f: Feedback) -> tuple[Optional[str], Optional[str]]:
    user = db.query(User).filter(User.id == f.user_id).first()
    replier = db.query(User).filter(User.id == f.replied_by).first() if f.replied_by else None
    return (user.name if user else None, replier.name if replier else None)


def create_feedback(db: Session, current_user: User, data: FeedbackCreate) -> FeedbackOut:
    feedback = Feedback(
        user_id=current_user.id,
        type=FeedbackType(data.type) if data.type in [t.value for t in FeedbackType] else FeedbackType.OTHER,
        title=data.title,
        content=data.content,
        contact=data.contact,
    )
    db.add(feedback)
    db.commit()
    db.refresh(feedback)
    return _to_out(feedback, current_user.name, None)


def _base_query(db: Session, current_user: User):
    query = db.query(Feedback).outerjoin(User, User.id == Feedback.user_id)
    # 非管理员只能看自己的反馈
    if current_user.role != UserRole.ADMIN:
        query = query.filter(Feedback.user_id == current_user.id)
    return query


def _filtered_query(db: Session, current_user: User, status: Optional[str], type: Optional[str], q: Optional[str]):
    query = _base_query(db, current_user)
    if status:
        query = query.filter(Feedback.status == status)
    if type:
        query = query.filter(Feedback.type == type)
    keyword = (q or "").strip()
    if keyword:
        like = f"%{keyword}%"
        query = query.filter(or_(
            Feedback.title.like(like),
            Feedback.content.like(like),
            User.name.like(like),
        ))
    return query


def feedback_stats(db: Session, current_user: User) -> dict[str, int]:
    counts = {s.value: 0 for s in FeedbackStatus}
    rows = (
        _base_query(db, current_user)
        .with_entities(Feedback.status, func.count(Feedback.id))
        .group_by(Feedback.status)
        .all()
    )
    for status, count in rows:
        key = status.value if hasattr(status, "value") else str(status)
        counts[key] = count
    counts["total"] = sum(v for k, v in counts.items() if k != "total")
    return counts


def list_feedbacks_page(
    db: Session,
    current_user: User,
    status: Optional[str] = None,
    type: Optional[str] = None,
    q: Optional[str] = None,
    page: int = 1,
    page_size: int = 20,
) -> FeedbackPageOut:
    query = _filtered_query(db, current_user, status, type, q)
    total = query.count()
    feedbacks = (
        query.order_by(desc(Feedback.created_at))
        .offset((page - 1) * page_size)
        .limit(page_size)
        .all()
    )
    items = []
    for f in feedbacks:
        user_name, replier_name = _resolve_names(db, f)
        items.append(_to_out(f, user_name, replier_name))
    return FeedbackPageOut(
        items=items,
        total=total,
        page=page,
        page_size=page_size,
        stats=feedback_stats(db, current_user),
    )


def list_feedbacks(
    db: Session,
    current_user: User,
    status: Optional[str] = None,
    type: Optional[str] = None,
    page: int = 1,
    page_size: int = 20,
) -> list[FeedbackOut]:
    query = _filtered_query(db, current_user, status, type, None)

    feedbacks = (
        query.order_by(desc(Feedback.created_at))
        .offset((page - 1) * page_size)
        .limit(page_size)
        .all()
    )
    result = []
    for f in feedbacks:
        user_name, replier_name = _resolve_names(db, f)
        result.append(_to_out(f, user_name, replier_name))
    return result


def get_feedback_detail(db: Session, current_user: User, feedback_id: int) -> FeedbackOut:
    feedback = db.query(Feedback).filter(Feedback.id == feedback_id).first()
    if not feedback:
        raise HTTPException(status_code=404, detail="反馈不存在")

    # 非管理员只能看自己的反馈
    if current_user.role != UserRole.ADMIN and feedback.user_id != current_user.id:
        raise HTTPException(status_code=403, detail="无权访问")

    user_name, replier_name = _resolve_names(db, feedback)
    return _to_out(feedback, user_name, replier_name)


# 反馈回复目标状态：仅允许收敛到终态 RESOLVED/REJECTED
_FEEDBACK_REPLY_TARGETS = {FeedbackStatus.RESOLVED, FeedbackStatus.REJECTED}


def reply_feedback(db: Session, current_user: User, feedback_id: int, data: FeedbackReply) -> FeedbackOut:
    if current_user.role != UserRole.ADMIN:
        raise HTTPException(status_code=403, detail="仅管理员可回复")

    feedback = db.query(Feedback).filter(Feedback.id == feedback_id).first()
    if not feedback:
        raise HTTPException(status_code=404, detail="反馈不存在")

    # 状态机校验：仅 PENDING/PROCESSING 可回复；终态（RESOLVED/REJECTED）不可回复、不可再改
    if feedback.status in _FEEDBACK_REPLY_TARGETS:
        raise HTTPException(status_code=400, detail="反馈已办结，不可再回复")

    feedback.reply = data.reply
    feedback.status = (
        FeedbackStatus(data.status)
        if data.status in [s.value for s in _FEEDBACK_REPLY_TARGETS]
        else FeedbackStatus.RESOLVED
    )
    feedback.replied_by = current_user.id
    feedback.replied_at = datetime.now(timezone.utc)

    db.commit()
    db.refresh(feedback)

    user_name = db.query(User).filter(User.id == feedback.user_id).first().name
    try:
        action = "已回复" if feedback.status == FeedbackStatus.RESOLVED else "已处理"
        send_notification(
            db,
            feedback.user_id,
            title=f"你的反馈{action}",
            content=f"你提交的反馈「{feedback.title}」已有处理结果，点击查看详情。",
            notification_type=NotificationType.FEEDBACK,
            link="/student/feedback",
            related_id=feedback.id,
            sender_id=current_user.id,
        )
    except Exception:
        pass
    return _to_out(feedback, user_name, current_user.name)


def mark_feedback_processing(db: Session, current_user: User, feedback_id: int) -> FeedbackOut:
    if current_user.role != UserRole.ADMIN:
        raise HTTPException(status_code=403, detail="仅管理员可处理")
    feedback = db.query(Feedback).filter(Feedback.id == feedback_id).first()
    if not feedback:
        raise HTTPException(status_code=404, detail="反馈不存在")
    if feedback.status in _FEEDBACK_REPLY_TARGETS:
        raise HTTPException(status_code=400, detail="反馈已办结，不可重复处理")
    if feedback.status == FeedbackStatus.PENDING:
        feedback.status = FeedbackStatus.PROCESSING
        db.commit()
        db.refresh(feedback)
        try:
            send_notification(
                db,
                feedback.user_id,
                title="你的反馈已受理",
                content=f"你提交的反馈「{feedback.title}」正在处理中，请耐心等待。",
                notification_type=NotificationType.FEEDBACK,
                link="/student/feedback",
                related_id=feedback.id,
                sender_id=current_user.id,
            )
        except Exception:
            pass
    user_name = db.query(User).filter(User.id == feedback.user_id).first().name
    return _to_out(feedback, user_name, current_user.name)


def get_feedback_word_cloud(db: Session, current_user: User, top_n: int = 60) -> list[FeedbackWordOut]:
    """基于全部反馈的标题+内容，用 jieba 分词统计关键词频次，返回词云数据。

    管理员统计全部反馈；普通用户仅统计自己的反馈。
    """
    query = db.query(Feedback)
    if current_user.role != UserRole.ADMIN:
        query = query.filter(Feedback.user_id == current_user.id)

    feedbacks = query.all()
    pieces = []
    for f in feedbacks:
        if f.title:
            pieces.append(f.title)
        if f.content:
            pieces.append(f.content)

    full_text = "\n".join(pieces)
    if not full_text.strip():
        return []

    # 分词过滤：允许单字中文（如"好/快/慢"），丢弃纯英文单字符、纯数字、纯标点、停用词
    tokens: list[str] = []
    for word in jieba.lcut(full_text):
        w = word.strip()
        if not w:
            continue
        if re.fullmatch(r"[\dA-Za-z]", w):
            continue
        if len(w) < 2 and not re.fullmatch(r"[\u4e00-\u9fa5]", w):
            continue
        if w in _STOPWORDS:
            continue
        # 仅保留中文/英文/数字混合的真实词条，丢弃纯标点、空白等
        if not re.search(r"[\u4e00-\u9fa5a-zA-Z0-9]", w):
            continue
        if re.fullmatch(r"[\d\W_]+", w):
            continue
        tokens.append(w)

    # 词频统计：单个词 + 相邻双词组合（如"成绩分析""网络稳定"），提升词云丰富度与可读性
    counter: Counter = Counter(tokens)
    for i in range(len(tokens) - 1):
        a, b = tokens[i], tokens[i + 1]
        if len(a) >= 2 and len(b) >= 2:
            counter[a + b] += 1

    return [
        FeedbackWordOut(word=w, count=c)
        for w, c in counter.most_common(top_n)
    ]