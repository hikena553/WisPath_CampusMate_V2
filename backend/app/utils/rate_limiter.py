"""速率限制（数据库持久化，跨 worker / 重启不重置）。

- 滑动窗口命中记录落在 `rate_limit_hits` 表（`api/registry` 之外的小日志表，按 1 小时保留定期清理）；
- DB 不可用时按项目约定 fail-open（放行 + 60 秒退避），避免把登录整体打死；
- 旁路规则不变：仅 ENV=development 且 TESTING=1 时跳过限流（测试友好）。

精度说明：`SELECT COUNT` 后 `INSERT` 不是原子占位，极端并发下同一窗口可能多放行少量请求；
对暴力破解限流足够，且避免引入 Redis。需要严格配额时再换成单行计数表。
"""
import logging
import os
import time

from fastapi import HTTPException
from sqlalchemy import delete, func, insert, select
from sqlalchemy.exc import SQLAlchemyError

from app.core.config import settings
from app.core.database import engine
from app.models.rate_limit import RateLimitHit

logger = logging.getLogger(__name__)

MAX_ATTEMPTS = 5
WINDOW_SECONDS = 60
_PRUNE_RETENTION_SECONDS = 3600
_FAIL_OPEN_BACKOFF_SECONDS = 60
_db_backoff_until = 0.0


def _rate_limit_enabled() -> bool:
    if settings.ENV != "development":
        return True
    return os.environ.get("TESTING") != "1"


def check_rate_limit(
    key: str,
    max_attempts: int,
    window_seconds: int,
    message: str,
) -> None:
    """通用滑动窗口限流。超限抛 429；DB 故障时放行（fail-open）。"""
    global _db_backoff_until
    if not _rate_limit_enabled():
        return
    if time.monotonic() < _db_backoff_until:
        return

    now = time.time()
    cutoff = now - window_seconds
    try:
        with engine.begin() as conn:
            count = conn.execute(
                select(func.count()).select_from(RateLimitHit).where(
                    RateLimitHit.key == key,
                    RateLimitHit.ts >= cutoff,
                )
            ).scalar_one()
            if count >= max_attempts:
                raise HTTPException(status_code=429, detail=message)
            conn.execute(insert(RateLimitHit).values(key=key, ts=now))
    except HTTPException:
        raise
    except SQLAlchemyError as exc:
        _db_backoff_until = time.monotonic() + _FAIL_OPEN_BACKOFF_SECONDS
        logger.warning("限流存储不可用，本次放行（fail-open）: %s", exc)


def check_login_rate_limit(ip: str) -> None:
    check_rate_limit(
        f"login:ip:{ip}",
        MAX_ATTEMPTS,
        WINDOW_SECONDS,
        f"登录尝试过于频繁，请{WINDOW_SECONDS}秒后再试",
    )


def reset_rate_limiter() -> None:
    """清空所有命中记录（测试与运维重置用）。"""
    global _db_backoff_until
    _db_backoff_until = 0.0
    try:
        with engine.begin() as conn:
            conn.execute(delete(RateLimitHit))
    except SQLAlchemyError as exc:
        logger.debug("重置限流记录失败（表可能尚未创建）: %s", exc)


def prune_expired_rate_limits(retention_seconds: int = _PRUNE_RETENTION_SECONDS) -> int:
    """删除早于保留期的命中记录，返回删除行数。"""
    cutoff = time.time() - retention_seconds
    try:
        with engine.begin() as conn:
            result = conn.execute(delete(RateLimitHit).where(RateLimitHit.ts < cutoff))
            deleted = int(result.rowcount or 0)
        if deleted:
            logger.info("[限流] 已清理 %d 条过期记录", deleted)
        return deleted
    except SQLAlchemyError as exc:
        logger.warning("[限流] 过期记录清理失败: %s", exc)
        return 0
