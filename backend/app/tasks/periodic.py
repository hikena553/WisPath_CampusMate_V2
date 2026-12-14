"""后台周期任务：统一在此登记与启停，避免业务逻辑散落在应用入口。"""
import asyncio
import contextlib
import logging
import os

logger = logging.getLogger(__name__)

REFRESH_INTERVAL_SECONDS = 1800
# 主动触达推送间隔：30 分钟扫一轮全体学生，命中规则即落库站内通知
PROACTIVE_INTERVAL_SECONDS = 1800
# 资源探针：10 分钟记一次内存/线程数
RESOURCE_PROBE_INTERVAL_SECONDS = 600
# 资讯账号发帖：与外部资讯抓取同节奏（30 分钟），转发新条目 + 到点补发每日汇总
MEDIA_PUBLISH_INTERVAL_SECONDS = 1800
# 聊天文件到期清理：每小时扫一次，删除超过 7 天的聊天文件
CHAT_FILE_CLEANUP_INTERVAL_SECONDS = 3600
# 资讯保留：每周清理一次超过 7 天的校园资讯
IMPRESSION_PURGE_INTERVAL_SECONDS = 7 * 24 * 3600
# 学习计划提醒：每小时检查一次，按“对象+当天”去重
PLAN_REMINDER_INTERVAL_SECONDS = 3600
# 限流命中记录：每 10 分钟清理 1 小时前的行（与 rate_limiter 的保留期一致）
RATE_LIMIT_PRUNE_INTERVAL_SECONDS = 600
RATE_LIMIT_RETENTION_SECONDS = 3600


def _process_stats() -> tuple[float, int] | None:
    """取当前进程 RSS(MB) 与线程数；psutil 未安装时返回 None（不影响主流程）。"""
    try:
        import psutil

        proc = psutil.Process()
        return proc.memory_info().rss / 1024 / 1024, proc.num_threads()
    except Exception:  # pragma: no cover - 依赖缺失/权限受限
        return None


async def _periodic_resource_probe() -> None:
    """定期记录内存与线程数（稳定性 p4_2）。

    "进程跑着跑着自己没了"最常见的原因之一就是内存持续上涨被系统干掉。
    有了这条时间序列，事后翻 app.log 就能看出是稳态（194MB 上下）还是
    一路爬升到崩溃——比猜省事得多。
    """
    while True:
        stats = _process_stats()
        if stats is not None:
            rss_mb, threads = stats
            logger.info("[资源] RSS=%.0fMB 线程数=%d", rss_mb, threads)
        await asyncio.sleep(RESOURCE_PROBE_INTERVAL_SECONDS)


async def _periodic_impression_refresh() -> None:
    """定期刷新心情印象数据。"""
    from app.services.impression_crawler import refresh_impression_data

    while True:
        try:
            await asyncio.to_thread(refresh_impression_data)
        except Exception:
            logger.exception("后台定期刷新任务异常")
        await asyncio.sleep(REFRESH_INTERVAL_SECONDS)


async def _periodic_impression_purge() -> None:
    """每周清理一次超过保留期的校园资讯（增量入库，不再全表替换）。"""
    from app.services.impression_crawler import purge_expired_impressions

    while True:
        try:
            await asyncio.to_thread(purge_expired_impressions)
        except Exception:
            logger.exception("资讯保留清理任务异常")
        await asyncio.sleep(IMPRESSION_PURGE_INTERVAL_SECONDS)


def _station_runtime() -> dict:
    """读取资讯站节奏配置（失败时返回空 dict，调用方自行回落默认值）。"""
    try:
        from app.services.media_account_service import station_runtime_settings

        return station_runtime_settings()
    except Exception:  # pragma: no cover - 配置读取失败不应中断周期任务
        logger.exception("读取资讯站节奏配置失败")
        return {}


async def _periodic_feed_refresh() -> None:
    """按资讯站配置的抓取间隔定期抓取外部资讯（论文/开源榜/智能体榜/权威要闻）入库。"""
    from app.services.feed_ingest import ingest_all

    while True:
        interval = REFRESH_INTERVAL_SECONDS
        try:
            runtime = _station_runtime()
            if runtime.get("is_enabled", True):
                await asyncio.to_thread(ingest_all)
            interval = max(300, int(runtime.get("ingest_interval_minutes") or 30) * 60)
        except Exception:
            logger.exception("后台定期外部资讯抓取异常")
        await asyncio.sleep(interval)


async def _periodic_media_publish() -> None:
    """资讯账号自动发帖：转发新入库资讯 + 到点补发每日重点汇总（内部幂等）。"""
    from app.services.media_account_service import run_media_publish_cycle

    while True:
        interval = MEDIA_PUBLISH_INTERVAL_SECONDS
        try:
            await run_media_publish_cycle()
            interval = max(
                300,
                int(_station_runtime().get("ingest_interval_minutes") or 30) * 60,
            )
        except Exception:
            logger.exception("后台资讯账号发帖异常")
        await asyncio.sleep(interval)


async def _periodic_proactive_push() -> None:
    """定期执行 AI 主动触达全量评估：命中规则即落库站内通知，实现服务端自动推送。"""
    from app.services.proactive_engine import evaluate_all

    while True:
        try:
            await asyncio.to_thread(evaluate_all)
        except Exception:
            logger.exception("后台主动触达推送异常")
        await asyncio.sleep(PROACTIVE_INTERVAL_SECONDS)


async def _periodic_plan_reminders() -> None:
    """学习计划到期/任务逾期提醒：服务端自动推送，不再依赖打开计划页。"""
    from app.services.plan_reminder_service import run_all

    while True:
        try:
            await asyncio.to_thread(run_all)
        except Exception:
            logger.exception("[计划提醒] 后台检查异常")
        await asyncio.sleep(PLAN_REMINDER_INTERVAL_SECONDS)


async def _periodic_chat_file_cleanup() -> None:
    """聊天文件到期清理：只保留 7 天，避免大文件长期占用服务器磁盘。"""
    from app.services.file_retention import purge_expired_chat_files

    while True:
        try:
            await asyncio.to_thread(purge_expired_chat_files)
        except Exception:
            logger.exception("[聊天文件] 到期清理异常")
        await asyncio.sleep(CHAT_FILE_CLEANUP_INTERVAL_SECONDS)


async def _periodic_profile_refresh() -> None:
    """学生画像每日刷新：行为数据进入画像，供推荐/Agent/RAG 使用。"""
    from datetime import date

    from app.services.student_profile_engine import refresh_all_profiles

    last_day = None
    while True:
        today = date.today()
        if last_day != today:
            try:
                await refresh_all_profiles()
                last_day = today
                logger.info("[画像] 每日刷新完成 date=%s", today)
            except Exception:
                logger.exception("[画像] 每日刷新异常")
        await asyncio.sleep(3600)


async def _periodic_rate_limit_prune() -> None:
    from app.utils.rate_limiter import prune_expired_rate_limits

    while True:
        if os.environ.get("TESTING") != "1":
            try:
                await asyncio.to_thread(prune_expired_rate_limits, RATE_LIMIT_RETENTION_SECONDS)
            except Exception:
                logger.exception("[限流] 过期记录清理异常")
        await asyncio.sleep(RATE_LIMIT_PRUNE_INTERVAL_SECONDS)


def start_periodic_tasks() -> list[asyncio.Task]:
    """创建全部周期任务，返回任务句柄供应用生命周期管理。"""
    from app.tasks.learning_alert import _periodic_learning_alert
    from app.tasks.academic_warning import _periodic_academic_warning

    return [
        asyncio.create_task(_periodic_impression_refresh()),
        # 资讯保留：每周清理超过 7 天的旧条目，累计抓取/清理量记录在系统设置
        asyncio.create_task(_periodic_impression_purge()),
        asyncio.create_task(_periodic_feed_refresh()),
        # 资讯账号：转发新资讯 + 每日 8 点后补发汇总帖（与抓取同节奏）
        asyncio.create_task(_periodic_media_publish()),
        # 学习预警 pipeline：每小时检查，内部按「每日一次」标记真正执行
        asyncio.create_task(_periodic_learning_alert()),
        # 学业预警：每日兜底扫描成绩（导入/改分时也会即时触发）
        asyncio.create_task(_periodic_academic_warning()),
        # AI 主动触达：每 30 分钟扫描全体学生，命中规则落到站内通知
        asyncio.create_task(_periodic_proactive_push()),
        # 学习计划：每小时检查到期/逾期并按天去重提醒
        asyncio.create_task(_periodic_plan_reminders()),
        # 聊天文件：每小时清理超过 7 天的文件（启动时先立即扫一遍）
        asyncio.create_task(_periodic_chat_file_cleanup()),
        # 学生画像：每天刷新一次（启动时先跑一遍，避免新部署画像为空）
        asyncio.create_task(_periodic_profile_refresh()),
        # 资源探针：每 10 分钟记录 RSS / 线程数，用于判断进程是否被内存拖死
        asyncio.create_task(_periodic_resource_probe()),
        # 限流记录：每 10 分钟清理 1 小时前的行（多 worker 下幂等）
        asyncio.create_task(_periodic_rate_limit_prune()),
    ]


async def stop_periodic_tasks(tasks: list[asyncio.Task]) -> None:
    """优雅取消全部周期任务。"""
    for task in tasks:
        task.cancel()
    for task in tasks:
        with contextlib.suppress(asyncio.CancelledError):
            await task