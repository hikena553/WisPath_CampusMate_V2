from datetime import datetime, timezone
from sqlalchemy import String, Float, Integer, DateTime, Index
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class EmotionRecord(Base):
    """学生通话/交互过程中的人脸情绪识别记录（情绪垃圾桶数据源）"""
    __tablename__ = "emotion_records"

    id: Mapped[int] = mapped_column(primary_key=True)
    user_id: Mapped[int] = mapped_column(index=True)
    # 情绪标签：neutral / happy / sad / angry / fearful / disgusted / surprised
    emotion: Mapped[str] = mapped_column(String(20))
    confidence: Mapped[float] = mapped_column(Float, default=0.0)
    # 来源场景：voice_call（语音通话）/ manual（手动）/ ai_dialog（对话情绪台账）等
    source: Mapped[str | None] = mapped_column(String(30), nullable=True)
    # 情绪摘要备注（ai_dialog 来源时存脱敏短句，供教师画像侧查看）
    note: Mapped[str | None] = mapped_column(String(200), nullable=True)
    # 情绪触发事件标签：study / relation / sleep / family / other
    trigger_tag: Mapped[str | None] = mapped_column(String(30), nullable=True)
    conversation_id: Mapped[int | None] = mapped_column(Integer, nullable=True)
    # 已消化时间：情绪回收站里把这条标记为「已放下」的时刻；空表示待消化
    resolved_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc)
    )

    __table_args__ = (
        # 按会话回溯情绪轨迹：WHERE conversation_id=?
        Index("ix_emotion_records_conversation", "conversation_id"),
        # 情绪回收站按用户 + 消化状态筛选
        Index("ix_emotion_records_user_resolved", "user_id", "resolved_at"),
    )