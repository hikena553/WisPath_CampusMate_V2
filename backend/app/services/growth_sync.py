"""成长档案同步：把管理端的关键动作旁路写入 growth_records。

覆盖场景（均默认开启）：
- 证书审核通过 → honor 记录（附带奖状图片链接）；
- 家访登记 / 家校沟通台账新增 → care 记录；
- 跟进任务办结 → care 记录。

统一约束：
- 幂等：同一学生 + 同一类型 + 同一标题只写一条，重复触发不刷屏；
- 旁路：任何失败只记日志，不影响主流程（审核 / 家访 / 沟通照常成功）。
"""
import logging
from datetime import date, datetime

from sqlalchemy.orm import Session

from app.models.growth import GrowthRecord, RecordType

logger = logging.getLogger(__name__)

AWARD_LEVEL_LABELS = {
    "school": "校级",
    "city": "市级",
    "province": "省级",
    "national": "国家级",
    "international": "国际级",
}


def _as_date(value) -> date:
    if isinstance(value, datetime):
        return value.date()
    if isinstance(value, date):
        return value
    if isinstance(value, str):
        for fmt in ("%Y-%m-%d", "%Y/%m/%d"):
            try:
                return datetime.strptime(value[:10], fmt).date()
            except ValueError:
                continue
    return date.today()


def record_exists(db: Session, student_id: int, rtype: RecordType, title: str) -> bool:
    return (
        db.query(GrowthRecord.id)
        .filter(
            GrowthRecord.student_id == student_id,
            GrowthRecord.type == rtype,
            GrowthRecord.title == title,
        )
        .first()
        is not None
    )


def sync_growth_record(
    db: Session,
    student_id: int | None,
    rtype: RecordType | str,
    title: str,
    description: str | None = None,
    when=None,
    attachment_url: str | None = None,
    **extra,
):
    """写入一条成长记录；已存在（同学生+类型+标题）或学生为空时跳过，失败不抛出。"""
    if not student_id or not title:
        return None
    try:
        rtype = RecordType(rtype)
        if record_exists(db, student_id, rtype, title):
            return None
        record = GrowthRecord(
            student_id=student_id,
            type=rtype,
            title=title[:200],
            description=description,
            date=_as_date(when),
            attachment_url=attachment_url,
            **extra,
        )
        db.add(record)
        db.flush()
        logger.info("成长档案同步：student=%s type=%s title=%s", student_id, rtype.value, title)
        return record
    except Exception:
        logger.exception("成长档案同步失败：student=%s title=%s", student_id, title)
        db.rollback()
        return None


def sync_certificate_approved(db: Session, cert) -> None:
    """证书审核通过 → honor 成长记录（附带奖状图片）。"""
    sync_growth_record(
        db,
        cert.student_id,
        RecordType.HONOR,
        cert.title,
        description=cert.description or cert.competition_name,
        when=cert.date,
        attachment_url=cert.image_url,
        honor_level=AWARD_LEVEL_LABELS.get(cert.award_level.value if cert.award_level else "", None),
    )


def sync_home_visit(db: Session, visit) -> None:
    """家访登记 → care 成长记录。标题带日期，同一天重复登记不重复写。"""
    visit_date = _as_date(visit.visit_date)
    sync_growth_record(
        db,
        visit.student_id,
        RecordType.CARE,
        f"家访记录（{visit_date.isoformat()}）",
        description=visit.content,
        when=visit_date,
    )


def sync_contact_log(db: Session, log) -> None:
    """家校沟通台账新增 → care 成长记录。"""
    log_date = _as_date(getattr(log, "log_date", None) or getattr(log, "created_at", None))
    sync_growth_record(
        db,
        log.student_id,
        RecordType.CARE,
        f"家校沟通（{log_date.isoformat()}）",
        description=log.content_summary,
        when=log_date,
    )


def sync_task_done(db: Session, task) -> None:
    """跟进任务办结 → care 成长记录（任务未关联学生时跳过）。"""
    if not getattr(task, "student_id", None):
        return
    sync_growth_record(
        db,
        task.student_id,
        RecordType.CARE,
        f"跟进办结 · {task.title}",
        description=task.detail,
        when=date.today(),
    )
