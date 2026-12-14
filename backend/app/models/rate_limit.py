from sqlalchemy import BigInteger, Double, Index, Integer, String
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class RateLimitHit(Base):
    """限流滑动窗口命中记录：跨进程/重启持久化，定期清理。

    - ts 用 epoch 秒（Double）：MySQL 的 FLOAT 在 1.7e9 量级会丢精度；
    - SQLite 只有 `INTEGER PRIMARY KEY` 才自增，因此 id 用 variant 降级。
    """

    __tablename__ = "rate_limit_hits"
    __table_args__ = (
        Index("ix_rate_limit_hits_key_ts", "key", "ts"),
        Index("ix_rate_limit_hits_ts", "ts"),
    )

    id: Mapped[int] = mapped_column(
        BigInteger().with_variant(Integer(), "sqlite"), primary_key=True
    )
    key: Mapped[str] = mapped_column(String(128), nullable=False)
    ts: Mapped[float] = mapped_column(Double, nullable=False)
