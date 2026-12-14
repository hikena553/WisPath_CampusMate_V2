"""学业预警定时兜底：每日扫描一次成绩并按台账去重。"""
import asyncio
import logging
import os
from datetime import date

logger = logging.getLogger(__name__)

CHECK_INTERVAL_SECONDS = 3600
LAST_RUN_KEY = "academic_warning_last_run"


def run_daily_scan(force: bool = False) -> dict:
    from app.core.database import SessionLocal
    from app.models.setting import SystemSetting
    from app.services import academic_warning_service

    db = SessionLocal()
    try:
        today = date.today().isoformat()
        row = db.query(SystemSetting).filter(SystemSetting.key == LAST_RUN_KEY).first()
        if not force and row and row.value == today:
            return {"skipped": True, "reason": "already_ran_today"}
        stats = academic_warning_service.scan(db)
        if row:
            row.value = today
        else:
            db.add(SystemSetting(key=LAST_RUN_KEY, value=today))
        db.commit()
        return stats
    except Exception:
        logger.exception("[ACADEMIC-WARNING] 扫描执行失败")
        return {"error": "scan_failed"}
    finally:
        db.close()


async def _periodic_academic_warning() -> None:
    while True:
        if os.environ.get("TESTING") != "1":
            await asyncio.to_thread(run_daily_scan)
        await asyncio.sleep(CHECK_INTERVAL_SECONDS)
