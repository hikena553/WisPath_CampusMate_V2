"""成绩驱动学业预警：规则评估、台账 upsert、通知与跟进任务。

设计边界：
- 只读 ``grades`` 表；不依赖画像快照（荣誉/成长记录不应稀释成绩风险）。
- 心理危机触发的 ``care_events(event_type=academic)`` 仍留在关怀日历，不在此重复。
- 预警台账独立于通知：通知只是触达，管理端台账才是处置入口。
"""
from __future__ import annotations

import json
from dataclasses import dataclass
from datetime import date, datetime, timedelta

from sqlalchemy import func
from sqlalchemy.orm import Session

from app.models.academic import Grade
from app.models.academic_warning import AcademicWarning
from app.models.notification import NotificationType
from app.models.setting import SystemSetting
from app.models.teacher_task import TaskPriority, TaskSourceType
from app.models.user import User, UserRole
from app.services import teacher_task_service
from app.services.notification_service import send_notification

SETTING_KEY = "academic_warning_rules"

DEFAULT_RULES = {
    "enabled": True,
    "fail_score": 60.0,
    "fail_count": 3,
    "gpa_low": 2.0,
    "gpa_drop": 0.3,
    "severe_fail_score": 50.0,
    "severe_gpa_low": 1.5,
    "severe_gpa_drop": 0.6,
}

RULE_LABELS = {
    "fail_course": "单科不及格",
    "fail_count": "不及格门数",
    "gpa_low": "学期绩点偏低",
    "gpa_drop": "绩点下滑",
}

SEVERITY_LABELS = {"mild": "轻度", "moderate": "中度", "severe": "严重"}
SEVERITY_RANK = {"mild": 1, "moderate": 2, "severe": 3}
STATUS_LABELS = {
    "pending": "待处置",
    "following": "跟进中",
    "closed": "已闭环",
    "dismissed": "已忽略",
}

STUDENT_LINK = "/student/schedule?tab=grades"
ADMIN_LINK = "/admin/care?tab=academic"


@dataclass
class WarningCandidate:
    rule_code: str
    severity: str
    semester: str
    course_name: str
    title: str
    detail: str
    metric: dict


def load_rules(db: Session) -> dict:
    row = db.query(SystemSetting).filter(SystemSetting.key == SETTING_KEY).first()
    rules = dict(DEFAULT_RULES)
    if row and row.value:
        try:
            rules.update(json.loads(row.value))
        except (ValueError, TypeError):
            pass
    return rules


def save_rules(db: Session, rules: dict) -> dict:
    merged = dict(DEFAULT_RULES)
    merged.update({k: v for k, v in rules.items() if k in DEFAULT_RULES})
    row = db.query(SystemSetting).filter(SystemSetting.key == SETTING_KEY).first()
    if row:
        row.value = json.dumps(merged, ensure_ascii=False)
    else:
        db.add(SystemSetting(key=SETTING_KEY, value=json.dumps(merged, ensure_ascii=False)))
    db.commit()
    return merged


def _avg(values: list[float]) -> float | None:
    return round(sum(values) / len(values), 2) if values else None


def _grade_semesters(grades: list[Grade]) -> dict[str, list[Grade]]:
    grouped: dict[str, list[Grade]] = {}
    for grade in grades:
        if not grade.semester:
            continue
        grouped.setdefault(grade.semester, []).append(grade)
    return grouped


def evaluate_student(db: Session, student_id: int, semester: str | None = None) -> list[WarningCandidate]:
    """按规则生成候选预警；不做落库。"""
    rules = load_rules(db)
    if not rules.get("enabled", True):
        return []

    grades = db.query(Grade).filter(Grade.student_id == student_id).all()
    if not grades:
        return []
    by_semester = _grade_semesters(grades)
    if not by_semester:
        return []

    latest_sem = semester if semester in by_semester else sorted(by_semester.keys(), reverse=True)[0]
    latest = by_semester[latest_sem]
    previous_sem = next((s for s in sorted(by_semester.keys(), reverse=True) if s < latest_sem), None)
    previous = by_semester.get(previous_sem, []) if previous_sem else []

    latest_gpa = _avg([g.gpa for g in latest if g.gpa is not None])
    prev_gpa = _avg([g.gpa for g in previous if g.gpa is not None]) if previous else None
    fail_score = float(rules.get("fail_score", 60))
    fails = [g for g in latest if g.score is not None and g.score < fail_score]
    fail_count = len(fails)

    candidates: list[WarningCandidate] = []
    metric_base = {
        "semester": latest_sem,
        "gpa": latest_gpa,
        "prev_semester": previous_sem,
        "prev_gpa": prev_gpa,
        "fail_count": fail_count,
        "thresholds": {
            "fail_score": fail_score,
            "fail_count": rules.get("fail_count", 3),
            "gpa_low": rules.get("gpa_low", 2.0),
            "gpa_drop": rules.get("gpa_drop", 0.3),
        },
    }

    for grade in fails:
        severe = grade.score is not None and grade.score < float(rules.get("severe_fail_score", 50))
        candidates.append(
            WarningCandidate(
                rule_code="fail_course",
                severity="severe" if severe else "moderate",
                semester=latest_sem,
                course_name=grade.course_name,
                title=f"《{grade.course_name}》不及格",
                detail=f"{latest_sem}《{grade.course_name}》得分 {grade.score}，低于 {fail_score:g} 分预警线。",
                metric={**metric_base, "course_name": grade.course_name, "score": grade.score},
            )
        )

    fail_count_line = int(rules.get("fail_count", 3))
    if fail_count >= fail_count_line > 0:
        listed = "、".join(g.course_name for g in fails[:6])
        more = "等" if len(fails) > 6 else ""
        candidates.append(
            WarningCandidate(
                rule_code="fail_count",
                severity="severe",
                semester=latest_sem,
                course_name="",
                title=f"本学期 {fail_count} 门课程不及格",
                detail=f"{latest_sem} 有 {fail_count} 门课程未及格：{listed}{more}。",
                metric={**metric_base, "courses": [g.course_name for g in fails]},
            )
        )

    gpa_low = float(rules.get("gpa_low", 2.0))
    if latest_gpa is not None and latest_gpa < gpa_low:
        severe = latest_gpa < float(rules.get("severe_gpa_low", 1.5))
        candidates.append(
            WarningCandidate(
                rule_code="gpa_low",
                severity="severe" if severe else "moderate",
                semester=latest_sem,
                course_name="",
                title="学期绩点偏低",
                detail=f"{latest_sem} 平均绩点 {latest_gpa}，低于 {gpa_low:g} 的预警线。",
                metric={**metric_base},
            )
        )

    gpa_drop = float(rules.get("gpa_drop", 0.3))
    if latest_gpa is not None and prev_gpa is not None and latest_gpa < prev_gpa - gpa_drop:
        delta = round(prev_gpa - latest_gpa, 2)
        severe = delta >= float(rules.get("severe_gpa_drop", 0.6))
        candidates.append(
            WarningCandidate(
                rule_code="gpa_drop",
                severity="severe" if severe else "moderate",
                semester=latest_sem,
                course_name="",
                title="绩点较上学期下滑",
                detail=f"{previous_sem} → {latest_sem}：平均绩点 {prev_gpa} → {latest_gpa}，下降 {delta}。",
                metric={**metric_base, "delta": delta},
            )
        )

    return candidates


def _warning_key(student_id: int, candidate: WarningCandidate) -> tuple[int, str, str, str]:
    return (student_id, candidate.rule_code, candidate.semester, candidate.course_name)


def latest_semester_for_student(db: Session, student_id: int, semester: str | None = None) -> str | None:
    grades = db.query(Grade.semester).filter(Grade.student_id == student_id).distinct().all()
    semesters = sorted({value for (value,) in grades if value}, reverse=True)
    if not semesters:
        return None
    if semester and semester in semesters:
        return semester
    return semesters[0]


def upsert_candidates(
    db: Session,
    student_id: int,
    candidates: list[WarningCandidate],
    semester: str | None = None,
    now: datetime | None = None,
) -> tuple[int, int, int]:
    """落库并处理恢复项；返回 (created, updated, dismissed)。"""
    now = now or datetime.now()
    created = updated = dismissed = 0
    keys: set[tuple[str, str, str]] = set()
    target_semester = semester or (candidates[0].semester if candidates else None)

    for candidate in candidates:
        key = (candidate.rule_code, candidate.semester, candidate.course_name)
        keys.add(key)
        warning = (
            db.query(AcademicWarning)
            .filter(
                AcademicWarning.student_id == student_id,
                AcademicWarning.rule_code == candidate.rule_code,
                AcademicWarning.semester == candidate.semester,
                AcademicWarning.course_name == candidate.course_name,
            )
            .first()
        )
        payload = {
            "title": candidate.title,
            "detail": candidate.detail,
            "metric_json": json.dumps(candidate.metric, ensure_ascii=False),
            "last_evaluated_at": now,
        }
        if warning:
            escalated = (
                warning.status in ("pending", "following")
                and SEVERITY_RANK.get(candidate.severity, 0) > SEVERITY_RANK.get(warning.severity, 0)
            )
            for key_name, value in payload.items():
                setattr(warning, key_name, value)
            if escalated:
                warning.severity = candidate.severity
                warning.notified_at = None
            updated += 1
        else:
            warning = AcademicWarning(
                student_id=student_id,
                rule_code=candidate.rule_code,
                severity=candidate.severity,
                status="pending",
                semester=candidate.semester,
                course_name=candidate.course_name,
                first_detected_at=now,
                **payload,
            )
            db.add(warning)
            created += 1

    # 指标已恢复的待处置预警自动忽略；跟进中/已闭环的由管理员决定
    if target_semester:
        stale = (
            db.query(AcademicWarning)
            .filter(
                AcademicWarning.student_id == student_id,
                AcademicWarning.status == "pending",
                AcademicWarning.semester == target_semester,
            )
            .all()
        )
        for warning in stale:
            if (warning.rule_code, warning.semester, warning.course_name) not in keys:
                warning.status = "dismissed"
                warning.closed_at = now
                warning.resolution_note = "指标已恢复，系统自动关闭"
                dismissed += 1

    db.flush()
    return created, updated, dismissed


def scan(
    db: Session,
    *,
    student_ids: list[int] | None = None,
    class_id: int | None = None,
    semester: str | None = None,
) -> dict:
    """评估指定范围学生，落库后发送新预警通知。"""
    query = db.query(User).filter(User.role == UserRole.STUDENT)
    if student_ids:
        query = query.filter(User.id.in_(student_ids))
    elif class_id:
        query = query.filter(User.class_group_id == class_id)
    else:
        query = query.filter(
            User.id.in_(db.query(Grade.student_id).distinct())
        )
    students = query.all()

    created = updated = dismissed = notified = 0
    touched: list[tuple[AcademicWarning, User]] = []
    for student in students:
        sem = semester or latest_semester_for_student(db, student.id)
        candidates = evaluate_student(db, student.id, semester)
        c, u, d = upsert_candidates(db, student.id, candidates, semester=sem)
        created += c
        updated += u
        dismissed += d
        if c or u:
            # flush 后拿 id；通知在 commit 之后发，避免 send_notification 提前提交
            for warning in (
                db.query(AcademicWarning)
                .filter(
                    AcademicWarning.student_id == student.id,
                    AcademicWarning.status.in_(["pending", "following"]),
                    AcademicWarning.notified_at.is_(None),
                )
                .all()
            ):
                touched.append((warning, student))

    db.commit()

    for warning, student in touched:
        if notify_warning(db, warning, student):
            notified += 1

    return {
        "students": len(students),
        "created": created,
        "updated": updated,
        "dismissed": dismissed,
        "notified": notified,
    }


def notify_warning(db: Session, warning: AcademicWarning, student: User | None = None) -> bool:
    student = student or db.get(User, warning.student_id)
    if not student:
        return False
    severity = SEVERITY_LABELS.get(warning.severity, warning.severity)
    content = f"{warning.detail or warning.title}（{severity}）请到成绩分析查看并制定提升计划。"
    send_notification(
        db,
        student.id,
        title=f"学业预警：{warning.title}",
        content=content,
        notification_type=NotificationType.SYSTEM,
        link=STUDENT_LINK,
        related_id=warning.id,
    )

    # 管理员通知：优先导师；没有导师只入台账，不群发
    if student.tutor_id:
        tutor = db.get(User, student.tutor_id)
        if tutor and tutor.role == UserRole.ADMIN:
            send_notification(
                db,
                tutor.id,
                title=f"学业预警：{student.name} · {warning.title}",
                content=f"{student.name}（{student.username}）触发{severity}学业预警：{warning.detail or warning.title}",
                notification_type=NotificationType.SYSTEM,
                link=ADMIN_LINK,
                related_id=warning.id,
            )

    warning.notified_at = datetime.now()
    db.commit()
    return True


def create_follow_up_task(db: Session, warning: AcademicWarning, admin_id: int) -> int:
    student = db.get(User, warning.student_id)
    task = teacher_task_service.create_task(
        db,
        teacher_id=admin_id,
        title=f"学业帮扶：{student.name if student else warning.student_id} · {warning.title}",
        detail=warning.detail,
        student_id=warning.student_id,
        due_at=date.today() + timedelta(days=3),
        source_type=TaskSourceType.ALERT,
        source_id=warning.id,
        rule_code=f"academic_{warning.rule_code}",
        priority=TaskPriority.HIGH if warning.severity == "severe" else TaskPriority.MID,
    )
    warning.teacher_task_id = task.id
    db.commit()
    return task.id


def serialize_warning(warning: AcademicWarning, student: User | None = None) -> dict:
    metric = {}
    if warning.metric_json:
        try:
            metric = json.loads(warning.metric_json)
        except (ValueError, TypeError):
            metric = {}
    return {
        "id": warning.id,
        "student_id": warning.student_id,
        "student_name": student.name if student else "",
        "student_no": student.username if student else "",
        "class_name": student.class_name if student else "",
        "rule_code": warning.rule_code,
        "rule_label": RULE_LABELS.get(warning.rule_code, warning.rule_code),
        "severity": warning.severity,
        "severity_label": SEVERITY_LABELS.get(warning.severity, warning.severity),
        "status": warning.status,
        "status_label": STATUS_LABELS.get(warning.status, warning.status),
        "semester": warning.semester,
        "course_name": warning.course_name,
        "title": warning.title,
        "detail": warning.detail,
        "metric": metric,
        "first_detected_at": warning.first_detected_at.isoformat() if warning.first_detected_at else "",
        "last_evaluated_at": warning.last_evaluated_at.isoformat() if warning.last_evaluated_at else "",
        "notified_at": warning.notified_at.isoformat() if warning.notified_at else None,
        "student_ack_at": warning.student_ack_at.isoformat() if warning.student_ack_at else None,
        "closed_at": warning.closed_at.isoformat() if warning.closed_at else None,
        "closed_by": warning.closed_by,
        "teacher_task_id": warning.teacher_task_id,
        "care_event_id": warning.care_event_id,
        "resolution_note": warning.resolution_note,
    }


def list_warnings(
    db: Session,
    *,
    student_id: int | None = None,
    status: str | None = None,
    severity: str | None = None,
    semester: str | None = None,
    class_id: int | None = None,
    keyword: str | None = None,
    page: int = 1,
    page_size: int = 20,
) -> tuple[list[dict], int]:
    query = db.query(AcademicWarning, User).join(User, User.id == AcademicWarning.student_id)
    if student_id is not None:
        query = query.filter(AcademicWarning.student_id == student_id)
    if status:
        query = query.filter(AcademicWarning.status == status)
    if severity:
        query = query.filter(AcademicWarning.severity == severity)
    if semester:
        query = query.filter(AcademicWarning.semester == semester)
    if class_id:
        query = query.filter(User.class_group_id == class_id)
    if keyword:
        like = f"%{keyword.strip()}%"
        query = query.filter(
            (User.name.like(like)) | (User.username.like(like)) | (AcademicWarning.course_name.like(like)) | (AcademicWarning.title.like(like))
        )
    total = query.count()
    rows = (
        query.order_by(AcademicWarning.first_detected_at.desc(), AcademicWarning.id.desc())
        .offset((page - 1) * page_size)
        .limit(page_size)
        .all()
    )
    return [serialize_warning(warning, student) for warning, student in rows], total


def summary(db: Session) -> dict:
    rows = (
        db.query(AcademicWarning.status, AcademicWarning.severity, func.count(AcademicWarning.id))
        .group_by(AcademicWarning.status, AcademicWarning.severity)
        .all()
    )
    by_status: dict[str, int] = {key: 0 for key in STATUS_LABELS}
    by_severity: dict[str, int] = {key: 0 for key in SEVERITY_LABELS}
    for status, severity, count in rows:
        by_status[status] = by_status.get(status, 0) + count
        by_severity[severity] = by_severity.get(severity, 0) + count
    return {
        "total": sum(by_status.values()),
        "pending": by_status.get("pending", 0),
        "following": by_status.get("following", 0),
        "closed": by_status.get("closed", 0),
        "dismissed": by_status.get("dismissed", 0),
        "severe": by_severity.get("severe", 0),
        "moderate": by_severity.get("moderate", 0),
        "mild": by_severity.get("mild", 0),
        "by_status": by_status,
        "by_severity": by_severity,
    }
