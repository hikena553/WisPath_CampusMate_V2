"""限流持久化：DB 表跨连接/重启计数、重置、清理与测试旁路。"""
import time

import pytest
from fastapi import HTTPException

from app.core.database import SessionLocal
from app.models.rate_limit import RateLimitHit
from app.utils.rate_limiter import (
    check_rate_limit,
    prune_expired_rate_limits,
    reset_rate_limiter,
)


@pytest.fixture()
def enabled(monkeypatch, client):
    """打开限流（开发环境默认旁路），并保证测试库已建表。"""
    monkeypatch.setenv("TESTING", "0")
    reset_rate_limiter()
    yield
    monkeypatch.setenv("TESTING", "1")
    reset_rate_limiter()


def _count() -> int:
    with SessionLocal() as db:
        return db.query(RateLimitHit).count()


def test_hits_are_persisted(enabled):
    check_rate_limit("unit:key", 2, 60, "too many")
    check_rate_limit("unit:key", 2, 60, "too many")
    assert _count() == 2
    with pytest.raises(HTTPException) as exc:
        check_rate_limit("unit:key", 2, 60, "too many")
    assert exc.value.status_code == 429
    # 被拒绝的请求不落库
    assert _count() == 2


def test_rows_from_other_connection_are_counted(enabled):
    now = time.time()
    with SessionLocal() as db:
        db.add_all([
            RateLimitHit(key="shared:key", ts=now - 1),
            RateLimitHit(key="shared:key", ts=now - 2),
        ])
        db.commit()
    # 另一个连接写入的行必须被看到（内存实现看不到）
    with pytest.raises(HTTPException):
        check_rate_limit("shared:key", 2, 60, "too many")


def test_reset_clears_rows(enabled):
    check_rate_limit("reset:key", 5, 60, "too many")
    assert _count() == 1
    reset_rate_limiter()
    assert _count() == 0


def test_prune_removes_old_rows(enabled):
    now = time.time()
    with SessionLocal() as db:
        db.add(RateLimitHit(key="old:key", ts=now - 7200))
        db.add(RateLimitHit(key="fresh:key", ts=now - 10))
        db.commit()
    deleted = prune_expired_rate_limits(3600)
    assert deleted == 1
    with SessionLocal() as db:
        assert db.query(RateLimitHit).count() == 1


def test_bypass_writes_nothing(client):
    reset_rate_limiter()
    before = _count()
    check_rate_limit("bypass:key", 1, 60, "too many")
    check_rate_limit("bypass:key", 1, 60, "too many")
    assert _count() == before
