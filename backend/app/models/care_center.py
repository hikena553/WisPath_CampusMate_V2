"""人文关怀中心：关怀日历事件 / 家访记录 / 正向激励，三子域同模块内聚。

- CareEvent：关怀日历事项（生日 / 困难学生 / 学业预警 / 其他），支持自动生成与手动添加；
- HomeVisitRecord：家访记录（时间 / 方式 / 对象 / 内容 / 后续计划）；
- PraiseRecord：正向激励（表扬 / 徽章）。

匿名求助入口不建新表，复用既有 Feedback 匿名通道，本模块只提供入口。
"""
import enum
from datetime import date, datetime

from sqlalchemy import Boolean, Date, DateTime, Enum as SAEnum, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class CareEventType(str, enum.Enum):
    BIRTHDAY = "birthday"      # 生日关怀
    DIFFICULTY = "difficulty"  # 困难学生
    ACADEMIC = "academic"      # 学业预警
    OTHER = "other"


class HomeVisitMethod(str, enum.Enum):
    HOME = "home"      # 实地家访
    PHONE = "phone"    # 电话
    VIDEO = "video"    # 视频
    SCHOOL = "school"  # 校内约谈家长
    OTHER = "other"


class PraiseType(str, enum.Enum):
    PRAISE = "praise"  # 口头 / 书面表扬
    BADGE = "badge"    # 徽章激励


class FollowUpStatus(str, enum.Enum):
    PENDING = "pending"  # 待回访
    DONE = "done"        # 已回访


class CareEvent(Base):
    __tablename__ = "care_events"

    id: Mapped[int] = mapped_column(primary_key=True)
    teacher_id: Mapped[int] = mapped_column(index=True)
    student_id: Mapped[int | None] = mapped_column(index=True, default=None)
    event_type: Mapped[CareEventType] = mapped_column(
        SAEnum(CareEventType), default=CareEventType.OTHER, index=True
    )
    # 关怀方式：谈心谈话 / 学业帮扶 / 生活帮扶 / 心理疏导 / 家校沟通 / 朋辈互助 / 资源链接 / 生日关怀 / AI 关怀 / 危机转介
    care_method: Mapped[str | None] = mapped_column(String(30), default=None, index=True)
    event_date: Mapped[date] = mapped_column(Date, index=True)
    title: Mapped[str] = mapped_column(String(200))
    note: Mapped[str | None] = mapped_column(Text, default=None)
    auto_generated: Mapped[bool] = mapped_column(Boolean, default=False)
    # 关怀事项执行状态：待处理 / 已完成；完成后写 done_at
    status: Mapped[FollowUpStatus] = mapped_column(
        SAEnum(FollowUpStatus), default=FollowUpStatus.PENDING, index=True
    )
    done_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.now)


class HomeVisitRecord(Base):
    __tablename__ = "home_visit_records"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    teacher_id: Mapped[int] = mapped_column(index=True)
    visit_date: Mapped[date] = mapped_column(Date, index=True)
    method: Mapped[HomeVisitMethod] = mapped_column(
        SAEnum(HomeVisitMethod), default=HomeVisitMethod.PHONE
    )
    content: Mapped[str] = mapped_column(Text)
    follow_up: Mapped[str | None] = mapped_column(Text, default=None)
    follow_up_status: Mapped[FollowUpStatus] = mapped_column(
        SAEnum(FollowUpStatus), default=FollowUpStatus.PENDING, index=True
    )
    follow_up_done_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    is_deleted: Mapped[bool] = mapped_column(Boolean, default=False)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.now)


class PraiseRecord(Base):
    __tablename__ = "praise_records"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    teacher_id: Mapped[int] = mapped_column(index=True)
    praise_type: Mapped[PraiseType] = mapped_column(SAEnum(PraiseType), default=PraiseType.PRAISE)
    badge_name: Mapped[str | None] = mapped_column(String(50), default=None)
    reason: Mapped[str] = mapped_column(Text)
    occurred_on: Mapped[date | None] = mapped_column(Date, default=None, index=True)
    # 学生确认收到激励的时间；为空视为未确认
    acknowledged_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    is_deleted: Mapped[bool] = mapped_column(Boolean, default=False)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.now)