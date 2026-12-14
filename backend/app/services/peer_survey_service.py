"""匿名问卷互评服务：问卷管理 + 匿名提交 + 聚合结果。

匿名保证（设计硬约束）：
- 答卷表不存提交人；防重使用 HMAC 匿名令牌，令牌不落任何接口返回体；
- 结果接口只返回聚合分布；样本量 < MIN_SAMPLE 时不出均分与分布，杜绝小样本反推；
- 建议列表仅在样本足够时返回。
"""
import hashlib
import hmac
import json
import logging
import re
from collections import defaultdict
from datetime import date, datetime, timedelta

from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.core.config import settings
from app.models.academic import College
from app.models.notification import NotificationType
from app.models.user import User, UserRole
from app.services.notification_service import send_batch_notifications, send_notification
from app.models.peer_survey import (
    PeerSurvey,
    PeerSurveyResponse,
    PeerSurveyStatus,
    PeerSurveyTargetType,
)

# 低于该样本量不出分布（防止小样本反推个人）
MIN_SAMPLE = 5

logger = logging.getLogger(__name__)


def _target_type(value: str | PeerSurveyTargetType | None) -> PeerSurveyTargetType:
    if isinstance(value, PeerSurveyTargetType):
        return value
    try:
        return PeerSurveyTargetType(value) if value else PeerSurveyTargetType.STUDENT
    except ValueError:
        return PeerSurveyTargetType.STUDENT


def _status(value: str | PeerSurveyStatus | None) -> PeerSurveyStatus:
    if isinstance(value, PeerSurveyStatus):
        return value
    try:
        return PeerSurveyStatus(value) if value else PeerSurveyStatus.DRAFT
    except ValueError:
        return PeerSurveyStatus.DRAFT


def _load_json(raw: str | None, fallback):
    if not raw:
        return fallback
    try:
        data = json.loads(raw)
        return data if isinstance(data, type(fallback)) else fallback
    except (ValueError, TypeError):
        return fallback


def compute_token(user_id: int, survey_id: int) -> str:
    """匿名令牌：HMAC 摘要，仅用于防重，不暴露身份。"""
    msg = f"peer-survey:{survey_id}:{user_id}".encode("utf-8")
    return hmac.new(settings.SECRET_KEY.encode("utf-8"), msg, hashlib.sha256).hexdigest()[:48]


def _serialize_survey(
    survey: PeerSurvey, response_count: int = 0, my_submitted: bool = False
) -> dict:
    return {
        "id": survey.id,
        "title": survey.title,
        "target_type": survey.target_type.value if survey.target_type else "student",
        "target_scope": survey.target_scope,
        "target_id": survey.target_id,
        "target_name": survey.target_name,
        "period": survey.period,
        "scale_hint": survey.scale_hint,
        "questions": _load_json(survey.questions_json, []),
        "status": survey.status.value if survey.status else "draft",
        "created_by": survey.created_by,
        "created_at": survey.created_at.isoformat() if survey.created_at else "",
        "response_count": response_count,
        "my_submitted": my_submitted,
    }


def _target_student(db: Session, survey: PeerSurvey) -> User | None:
    if survey.target_scope != "student" or not survey.target_id:
        return None
    return (
        db.query(User)
        .filter(User.id == survey.target_id, User.role == UserRole.STUDENT)
        .first()
    )


def _eligible_student_query(db: Session, survey: PeerSurvey):
    """问卷可见/可提交的学生范围。

    - college：该分院的学生；
    - student：被评学生同班同学，排除被评学生本人；
    - 旧问卷：学生评辅导员保持全体学生可见。
    """
    query = db.query(User).filter(User.role == UserRole.STUDENT)
    if survey.target_scope == "college":
        if not survey.target_name:
            return query.filter(False)
        return query.filter(User.college == survey.target_name)
    if survey.target_scope == "student":
        target = _target_student(db, survey)
        if not target:
            return query.filter(False)
        query = query.filter(User.id != target.id)
        if target.class_group_id:
            query = query.filter(User.class_group_id == target.class_group_id)
        elif target.college:
            # 未分班时退回到同学院，避免把评价范围扩大到全校
            query = query.filter(User.college == target.college)
        else:
            query = query.filter(False)
        return query
    if survey.target_type != PeerSurveyTargetType.STUDENT:
        return query.filter(False)
    return query


def is_eligible(db: Session, survey: PeerSurvey, user: User) -> bool:
    """当前用户是否在问卷对象范围内（管理员可查看全部）。"""
    if user.role == UserRole.ADMIN:
        return True
    if user.role != UserRole.STUDENT:
        return False
    return (
        _eligible_student_query(db, survey)
        .filter(User.id == user.id)
        .first()
        is not None
    )


def _notify_survey_open(db: Session, survey: PeerSurvey) -> None:
    """问卷开放时只通知对象范围内的学生；失败只记日志，不回滚问卷。"""
    try:
        if survey.target_scope is None and survey.target_type == PeerSurveyTargetType.PEER:
            # 旧版同行互评：对象已不存在，保留能力，通知管理员
            ids = [uid for (uid,) in db.query(User.id).filter(User.role == UserRole.ADMIN).all()]
            link = "/admin/surveys"
        else:
            ids = [
                uid
                for (uid,) in _eligible_student_query(db, survey)
                .with_entities(User.id)
                .all()
            ]
            link = "/student/surveys"
        if not ids:
            return
        send_batch_notifications(
            db,
            ids,
            title="新的匿名评价问卷",
            content=f"「{survey.title}」已开放，欢迎参与匿名评价。",
            notification_type=NotificationType.SYSTEM,
            link=link,
            related_id=survey.id,
        )
    except Exception:
        logger.warning("问卷开放通知失败 survey=%s", survey.id, exc_info=True)


def _clean_survey_questions(raw: list[dict] | None) -> list[dict]:
    """清洗 1–5 分量化维度：保留顺序、去重、限制数量。"""
    if not isinstance(raw, list):
        return []
    out: list[dict] = []
    keys: set[str] = set()
    for index, item in enumerate(raw):
        if not isinstance(item, dict):
            continue
        label = str(item.get("label") or "").strip()[:60]
        if not label:
            continue
        key = re.sub(r"[^a-z0-9_]", "", str(item.get("key") or "").lower())[:24]
        key = key or f"q{index + 1}"
        while key in keys:
            key = f"q{index + 1}_{len(keys)}"
        try:
            max_value = int(item.get("max") or 5)
        except (TypeError, ValueError):
            max_value = 5
        max_value = min(max(2, max_value), 10)
        keys.add(key)
        out.append({"key": key, "label": label, "max": max_value})
        if len(out) >= 12:
            break
    return out


def _resolve_target(db: Session, target_scope: str, target_id: int) -> str:
    if target_scope not in ("college", "student"):
        raise ValueError("对象范围无效")
    if target_scope == "college":
        college = db.query(College).filter(College.id == target_id).first()
        if not college:
            raise ValueError("所选分院不存在")
        return college.name
    student = (
        db.query(User)
        .filter(User.id == target_id, User.role == UserRole.STUDENT)
        .first()
    )
    if not student:
        raise ValueError("所选学生不存在")
    return student.name


def create_survey(
    db: Session,
    *,
    created_by: int,
    title: str,
    target_type: str | PeerSurveyTargetType = PeerSurveyTargetType.STUDENT,
    target_scope: str = "college",
    target_id: int = 0,
    period: str | None = None,
    scale_hint: str | None = None,
    questions: list[dict] | None = None,
    status: str | PeerSurveyStatus = PeerSurveyStatus.DRAFT,
) -> PeerSurvey:
    if _target_type(target_type) != PeerSurveyTargetType.STUDENT:
        raise ValueError("匿名问卷评价对象只能是学生")
    target_name = _resolve_target(db, target_scope, target_id)

    cleaned = _clean_survey_questions(questions)
    if not cleaned:
        raise ValueError("至少设置一个量化评价维度")

    survey = PeerSurvey(
        title=title.strip()[:200],
        target_type=PeerSurveyTargetType.STUDENT,
        target_scope=target_scope,
        target_id=target_id,
        target_name=target_name,
        period=period,
        scale_hint=(scale_hint or "1 分最低，5 分最高").strip()[:200],
        questions_json=json.dumps(cleaned, ensure_ascii=False),
        status=_status(status),
        created_by=created_by,
    )
    db.add(survey)
    db.commit()
    db.refresh(survey)
    if survey.status == PeerSurveyStatus.OPEN:
        _notify_survey_open(db, survey)
    return survey


def update_survey(
    db: Session,
    survey: PeerSurvey,
    *,
    title: str | None = None,
    target_scope: str | None = None,
    target_id: int | None = None,
    period: str | None = None,
    scale_hint: str | None = None,
    questions: list[dict] | None = None,
) -> PeerSurvey:
    """编辑问卷；已有答卷时禁止修改评价对象与题目，避免破坏统计口径。"""
    response_count = (
        db.query(PeerSurveyResponse)
        .filter(PeerSurveyResponse.survey_id == survey.id)
        .count()
    )

    if target_scope is not None or target_id is not None:
        if target_scope is None or target_id is None:
            raise ValueError("请同时选择对象范围与对象")
        if response_count and (
            target_scope != survey.target_scope or target_id != survey.target_id
        ):
            raise ValueError("已有答卷，不能修改评价对象")
        survey.target_name = _resolve_target(db, target_scope, target_id)
        survey.target_scope = target_scope
        survey.target_id = target_id

    if questions is not None:
        cleaned = _clean_survey_questions(questions)
        if not cleaned:
            raise ValueError("至少设置一个量化评价维度")
        current = _load_json(survey.questions_json, [])
        if response_count and cleaned != current:
            raise ValueError("已有答卷，不能修改评价维度")
        survey.questions_json = json.dumps(cleaned, ensure_ascii=False)

    if title is not None:
        title = title.strip()
        if not title:
            raise ValueError("问卷标题不能为空")
        survey.title = title[:200]
    # period / scale_hint 随编辑请求整体覆盖，允许传空值清空
    survey.period = period
    survey.scale_hint = (scale_hint or "").strip()[:200] or None

    db.commit()
    db.refresh(survey)
    return survey


def delete_survey(db: Session, survey: PeerSurvey) -> int:
    """删除问卷及其全部匿名答卷，返回删除的答卷数。"""
    deleted = (
        db.query(PeerSurveyResponse)
        .filter(PeerSurveyResponse.survey_id == survey.id)
        .delete(synchronize_session=False)
    )
    db.delete(survey)
    db.commit()
    return int(deleted or 0)


def duplicate_survey(db: Session, survey: PeerSurvey, *, created_by: int) -> PeerSurvey:
    """复制为草稿：保留对象、题目、周期与评分说明，不复制答卷。"""
    copy = PeerSurvey(
        title=(survey.title + "（副本）")[:200],
        target_type=PeerSurveyTargetType.STUDENT,
        target_scope=survey.target_scope,
        target_id=survey.target_id,
        target_name=survey.target_name,
        period=survey.period,
        scale_hint=survey.scale_hint,
        questions_json=survey.questions_json,
        status=PeerSurveyStatus.DRAFT,
        created_by=created_by,
    )
    db.add(copy)
    db.commit()
    db.refresh(copy)
    return copy


def get_survey(db: Session, survey_id: int) -> PeerSurvey | None:
    return db.query(PeerSurvey).filter(PeerSurvey.id == survey_id).first()


def list_surveys(
    db: Session,
    *,
    user: User | None = None,
    limit: int = 100,
    offset: int = 0,
) -> tuple[list[dict], int]:
    surveys = (
        db.query(PeerSurvey)
        .order_by(PeerSurvey.status.asc(), PeerSurvey.id.desc())
        .all()
    )
    if user is not None and user.role == UserRole.STUDENT:
        # 学生只能看到已开放且符合对象范围的问卷：草稿/已关闭问卷不应经 API 泄漏
        surveys = [
            s for s in surveys
            if s.status == PeerSurveyStatus.OPEN and is_eligible(db, s, user)
        ]
    total = len(surveys)
    page = surveys[offset : offset + limit]
    out: list[dict] = []
    for s in page:
        count = (
            db.query(PeerSurveyResponse)
            .filter(PeerSurveyResponse.survey_id == s.id)
            .count()
        )
        out.append(_serialize_survey(s, count))
    return out, total


def update_status(db: Session, survey: PeerSurvey, status: str) -> PeerSurvey:
    previous = survey.status
    survey.status = _status(status)
    db.commit()
    db.refresh(survey)
    if survey.status == PeerSurveyStatus.OPEN and previous != PeerSurveyStatus.OPEN:
        _notify_survey_open(db, survey)
    return survey


def submit_response(
    db: Session,
    *,
    survey: PeerSurvey,
    target_id: int,
    scores: dict[str, int],
    suggestion: str | None,
    token: str,
) -> PeerSurveyResponse:
    """匿名提交；同一问卷 + 同一对象 + 同一令牌只允许一次（数据库唯一约束兜底）。"""
    questions = _load_json(survey.questions_json, [])
    if not questions:
        raise ValueError("问卷没有可评分的维度")
    cleaned_scores: dict[str, int] = {}
    for question in questions:
        key = question.get("key")
        if not key:
            continue
        try:
            value = int(scores.get(key, 0))
        except (TypeError, ValueError):
            value = 0
        max_value = int(question.get("max") or 5)
        if value < 1 or value > max_value:
            raise ValueError("请完成全部量化评分")
        cleaned_scores[key] = value

    response = PeerSurveyResponse(
        survey_id=survey.id,
        target_teacher_id=target_id or survey.target_id or 0,
        scores_json=json.dumps(cleaned_scores, ensure_ascii=False),
        suggestion=(suggestion or "").strip()[:500] or None,
        anonymous_token=token,
    )
    db.add(response)
    try:
        db.commit()
    except IntegrityError:
        db.rollback()
        raise ValueError("你已提交过对该对象的评价")
    db.refresh(response)
    # 只告诉创建者“收到一份匿名评价”，不含任何提交人信息
    try:
        send_notification(
            db,
            user_id=survey.created_by,
            title="收到一份匿名评价",
            content=f"「{survey.title}」收到一份新的匿名评价。",
            notification_type=NotificationType.SYSTEM,
            link="/admin/surveys",
            related_id=survey.id,
        )
    except Exception:
        logger.warning("问卷提交通知失败 survey=%s", survey.id, exc_info=True)
    return response


def has_submitted(db: Session, survey_id: int, token: str) -> bool:
    return (
        db.query(PeerSurveyResponse)
        .filter(
            PeerSurveyResponse.survey_id == survey_id,
            PeerSurveyResponse.anonymous_token == token,
        )
        .first()
        is not None
    )


def aggregate(db: Session, survey: PeerSurvey, target_teacher_id: int | None = None) -> dict:
    """聚合结果：只出分布与均分，任何单条答卷不出接口。"""
    query = db.query(PeerSurveyResponse).filter(PeerSurveyResponse.survey_id == survey.id)
    if target_teacher_id is not None:
        query = query.filter(PeerSurveyResponse.target_teacher_id == target_teacher_id)
    responses = query.all()

    questions = _load_json(survey.questions_json, [])
    count = len(responses)
    enough = count >= MIN_SAMPLE

    stat_map: dict[str, dict] = {}
    for q in questions:
        key = q.get("key")
        if not key:
            continue
        stat_map[key] = {
            "key": key,
            "label": q.get("label") or key,
            "max": int(q.get("max") or 5),
            "average": None,
            "distribution": {},
            "response_count": count,
        }

    hits: dict[str, int] = {k: 0 for k in stat_map}
    if enough:
        sums: dict[str, float] = {k: 0.0 for k in stat_map}
        for r in responses:
            scores = _load_json(r.scores_json, {})
            for key in stat_map:
                val = scores.get(key)
                if isinstance(val, (int, float)):
                    sums[key] += float(val)
                    hits[key] += 1
                    stat_map[key]["distribution"][str(int(val))] = (
                        stat_map[key]["distribution"].get(str(int(val)), 0) + 1
                    )
        for key, item in stat_map.items():
            item["average"] = round(sums[key] / hits[key], 2) if hits[key] else None
            item["response_count"] = hits[key]

    averages = [i["average"] for i in stat_map.values() if i["average"] is not None]
    overall = round(sum(averages) / len(averages), 2) if averages else None

    suggestions: list[str] = []
    if enough:
        suggestions = [
            r.suggestion.strip()
            for r in responses
            if r.suggestion and r.suggestion.strip()
        ][:20]

    return {
        "survey_id": survey.id,
        "title": survey.title,
        "target_teacher_id": target_teacher_id if target_teacher_id is not None else survey.target_id,
        "target_scope": survey.target_scope,
        "target_name": survey.target_name,
        "scale_hint": survey.scale_hint,
        "response_count": count,
        "min_sample": MIN_SAMPLE,
        "enough_sample": enough,
        "overall_average": overall,
        "questions": list(stat_map.values()),
        "suggestions": suggestions,
    }


def overview(db: Session) -> dict:
    """管理员问卷总览：参与率、覆盖学生、近 14 天趋势与对象统计。

    只输出聚合数据：不包含填写人身份，也不包含任何匿名令牌。
    """
    surveys = db.query(PeerSurvey).order_by(PeerSurvey.id.desc()).all()
    responses = db.query(PeerSurveyResponse).all()
    by_survey: dict[int, list[PeerSurveyResponse]] = defaultdict(list)
    for response in responses:
        by_survey[response.survey_id].append(response)

    items: list[dict] = []
    covered_ids: set[int] = set()
    participation_rates: list[float] = []
    survey_overall: dict[int, float | None] = {}
    scope_counts = {"college": 0, "student": 0, "legacy": 0}

    for survey in surveys:
        scope_key = survey.target_scope if survey.target_scope in ("college", "student") else "legacy"
        scope_counts[scope_key] += 1
        eligible_ids = {
            uid
            for (uid,) in _eligible_student_query(db, survey)
            .with_entities(User.id)
            .all()
        }
        is_active = survey.status != PeerSurveyStatus.DRAFT
        if is_active:
            covered_ids.update(eligible_ids)
        count = len(by_survey.get(survey.id, []))
        audience = len(eligible_ids)
        rate = round(count / audience * 100, 1) if audience else 0.0
        if audience and is_active:
            participation_rates.append(rate)
        enough = count >= MIN_SAMPLE
        overall = None
        if enough:
            agg = aggregate(db, survey)
            overall = agg.get("overall_average")
        survey_overall[survey.id] = overall
        items.append(
            {
                "id": survey.id,
                "title": survey.title,
                "target_scope": survey.target_scope,
                "target_name": survey.target_name,
                "status": survey.status.value if survey.status else "draft",
                "response_count": count,
                "audience_count": audience,
                "participation_rate": rate,
                "overall_average": overall,
                "enough_sample": enough,
                "question_count": len(_load_json(survey.questions_json, [])),
                "period": survey.period,
            }
        )

    today = date.today()
    days = [today - timedelta(days=index) for index in range(13, -1, -1)]
    day_counts = {day.isoformat(): 0 for day in days}
    for response in responses:
        if not response.submitted_at:
            continue
        key = response.submitted_at.date().isoformat()
        if key in day_counts:
            day_counts[key] += 1
    trend = [{"date": key, "count": value} for key, value in day_counts.items()]

    target_map: dict[tuple[str, str], dict] = {}
    for survey in surveys:
        key = (survey.target_scope or "legacy", survey.target_name or "未指定")
        entry = target_map.setdefault(
            key,
            {
                "target_scope": key[0],
                "target_name": key[1],
                "survey_count": 0,
                "response_count": 0,
                "averages": [],
            },
        )
        entry["survey_count"] += 1
        entry["response_count"] += len(by_survey.get(survey.id, []))
        overall = survey_overall.get(survey.id)
        if overall is not None:
            entry["averages"].append(overall)

    targets: list[dict] = []
    for entry in target_map.values():
        averages = entry.pop("averages")
        entry["average"] = (
            round(sum(averages) / len(averages), 2) if averages else None
        )
        targets.append(entry)
    targets.sort(key=lambda item: (-item["response_count"], item["target_name"]))
    targets = targets[:12]

    return {
        "survey_count": len(surveys),
        "open_count": sum(
            1 for survey in surveys if survey.status == PeerSurveyStatus.OPEN
        ),
        "response_count": len(responses),
        "covered_students": len(covered_ids),
        "average_participation": (
            round(sum(participation_rates) / len(participation_rates), 1)
            if participation_rates
            else 0.0
        ),
        "scope_counts": scope_counts,
        "surveys": items,
        "trend": trend,
        "targets": targets,
    }


def my_results(db: Session, teacher_id: int) -> list[dict]:
    """我的被评结果：按问卷聚合（只含被评对象是自己的答卷）。"""
    surveys = (
        db.query(PeerSurvey)
        .join(PeerSurveyResponse, PeerSurveyResponse.survey_id == PeerSurvey.id)
        .filter(PeerSurveyResponse.target_teacher_id == teacher_id)
        .distinct()
        .all()
    )
    out: list[dict] = []
    for s in surveys:
        data = aggregate(db, s, target_teacher_id=teacher_id)
        data["period"] = s.period
        data["target_type"] = s.target_type.value if s.target_type else "peer"
        out.append(data)
    return out


def serialize(survey: PeerSurvey, response_count: int = 0, my_submitted: bool = False) -> dict:
    return _serialize_survey(survey, response_count, my_submitted)


# ==================== AI 辅助发起问卷 ====================
_TARGET_LABEL = {
    PeerSurveyTargetType.PEER: "同行互评（旧）",
    PeerSurveyTargetType.STUDENT: "学生评价",
}

# 大模型不可用时的本地兜底：按场景关键词推荐可聚合的评分维度
_DRAFT_RULES: list[tuple[tuple[str, ...], str, list[str]]] = [
    (
        ("教学", "课堂", "评教", "课程"),
        "课程教学反馈",
        ["讲解清晰", "课堂互动", "进度适中", "学习收获", "资料实用"],
    ),
    (
        ("活动", "比赛", "讲座", "培训"),
        "活动组织反馈",
        ["组织有序", "内容有用", "时间安排", "参与收获", "愿意推荐"],
    ),
    (
        ("家访", "家长", "家校", "沟通"),
        "家校沟通反馈",
        ["沟通及时", "信息清晰", "态度耐心", "协同有效"],
    ),
    (
        ("互评", "辅导员", "同事", "协作"),
        "辅导员互评",
        ["关心学生", "处事公正", "沟通及时", "工作负责"],
    ),
]

_DEFAULT_LABELS = {
    PeerSurveyTargetType.PEER: ["关心学生", "处事公正", "沟通及时", "工作负责"],
    PeerSurveyTargetType.STUDENT: ["学习态度", "纪律表现", "协作沟通", "文明礼仪", "成长进步"],
}


def _fallback_draft(scene: str, target: PeerSurveyTargetType) -> dict:
    hit = next((r for r in _DRAFT_RULES if any(k in scene for k in r[0])), None)
    labels = hit[2] if hit else _DEFAULT_LABELS[target]
    base = hit[1] if hit else (scene or _TARGET_LABEL[target])
    title = f"{datetime.now().year}年{_TARGET_LABEL[target]} · {base}"[:200]
    questions = [
        {"key": f"q{i + 1}", "label": label, "max": 5}
        for i, label in enumerate(labels)
    ]
    return {"title": title, "questions": questions, "source": "rule"}


def _clean_questions(raw: object) -> list[dict]:
    """清洗模型输出：3–8 个维度、中文标签、ASCII 键名、1–5 分。"""
    if not isinstance(raw, list):
        return []
    labels: list[str] = []
    keys: list[str] = []
    for item in raw:
        if isinstance(item, str):
            label, key = item.strip(), ""
        elif isinstance(item, dict):
            label = str(item.get("label") or item.get("name") or "").strip()
            key = str(item.get("key") or "").strip()
        else:
            continue
        label = label[:14]
        if not label or label in labels:
            continue
        key = re.sub(r"[^a-z0-9_]", "", key.lower())[:24] or f"q{len(labels) + 1}"
        if key in keys:
            key = f"q{len(labels) + 1}"
        labels.append(label)
        keys.append(key)
        if len(labels) >= 8:
            break
    return [
        {"key": keys[i], "label": labels[i], "max": 5}
        for i in range(len(labels))
    ]


async def ai_draft(scene: str, target_type: str | PeerSurveyTargetType) -> dict:
    """AI 辅助发起：场景描述 → 问卷标题 + 评价维度；模型不可用时本地规则兜底。"""
    target = _target_type(target_type)
    scene = (scene or "").strip()[:200]
    fallback = _fallback_draft(scene, target)

    prompt = (
        "你是高校辅导员的问卷设计助手。请根据下面的使用场景，设计一份匿名评价问卷。\n"
        f"评价类型：{_TARGET_LABEL[target]}；使用场景：{scene or '常规匿名互评'}。\n"
        "要求：\n"
        "1. 标题不超过 40 字，说明周期或对象；\n"
        "2. 给出 4–6 个可量化、可聚合的评价维度，每个维度为 1–5 分；\n"
        "3. 维度名称不超过 8 个汉字，具体可观察，不要空泛套话；\n"
        "4. 只输出 JSON，不要解释。格式："
        '{"title":"标题","questions":[{"key":"english_key","label":"维度名称","max":5}]}'
    )
    try:
        from app.services.llm_service import _parse_json_loose, complete

        raw = await complete(prompt, temperature=0.35, max_tokens=700)
        data = _parse_json_loose(raw) or {}
        questions = _clean_questions(data.get("questions"))
        if len(questions) < 3:
            raise ValueError("模型未返回足够的评价维度")
        title = str(data.get("title") or "").strip()[:200] or fallback["title"]
        return {"title": title, "questions": questions, "source": "ai"}
    except Exception:
        # 未配置模型 / 网络异常 / 输出不合法，一律静默降级，保证按钮永远有结果
        logger.warning("问卷 AI 生成失败，使用本地规则兜底", exc_info=True)
        return fallback


def now() -> datetime:
    return datetime.now()