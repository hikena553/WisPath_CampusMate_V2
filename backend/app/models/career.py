from datetime import datetime, timezone

from sqlalchemy import BigInteger, String, Integer, Text, Boolean, DateTime, Index, JSON
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class JobPlatform(Base):
    """就业平台目录（管理员维护；学生端「投递助手」按平台生成投递任务并跳转）。

    adapter 预留官方 API 接入位：semi_auto（当前：生成简历文件 + 跳转平台 + 记录状态），
    后续若有正式合作接口可新增 official_api 适配，无需改表结构。
    """

    __tablename__ = "job_platforms"

    id: Mapped[int] = mapped_column(primary_key=True)
    code: Mapped[str] = mapped_column(String(40), unique=True, index=True, comment="平台唯一标识")
    name: Mapped[str] = mapped_column(String(80), comment="平台名称")
    category: Mapped[str] = mapped_column(
        String(30), default="comprehensive", index=True,
        comment="comprehensive综合招聘 / soe央国企 / campus就业服务 / gig兼职外包",
    )
    entry_url: Mapped[str] = mapped_column(String(500), comment="平台首页或岗位入口")
    search_url_template: Mapped[str | None] = mapped_column(
        String(500), default=None, comment="岗位搜索深链模板，支持 {keyword} 占位",
    )
    domains: Mapped[list | None] = mapped_column(JSON, default=None, comment="域名白名单（展示/校验用）")
    enabled: Mapped[bool] = mapped_column(Boolean, default=True, index=True, comment="是否启用")
    sort_order: Mapped[int] = mapped_column(Integer, default=0, comment="排序，越小越靠前")
    adapter: Mapped[str] = mapped_column(String(30), default="semi_auto", comment="对接方式：semi_auto半自动投递")
    is_builtin: Mapped[bool] = mapped_column(Boolean, default=False, comment="内置平台，不可删除")
    remark: Mapped[str | None] = mapped_column(String(200), default=None, comment="备注")
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc), onupdate=lambda: datetime.now(timezone.utc),
    )


class JobApplication(Base):
    """简历投递记录（投递助手生成任务 → 跳转平台 → 学生回填/更新状态 → 统计）。"""

    __tablename__ = "job_applications"
    __table_args__ = (
        Index("ix_job_applications_user_status", "user_id", "status"),
        Index("ix_job_applications_user_created", "user_id", "created_at"),
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    user_id: Mapped[int] = mapped_column(index=True, comment="投递学生")
    platform_id: Mapped[int | None] = mapped_column(Integer, default=None, comment="就业平台 ID（平台删除后保留快照）")
    platform_name: Mapped[str] = mapped_column(String(80), comment="平台名称快照")
    job_key: Mapped[str | None] = mapped_column(String(60), default=None, comment="岗位知识库 key")
    job_title: Mapped[str] = mapped_column(String(120), comment="投递岗位")
    company: Mapped[str | None] = mapped_column(String(120), default=None, comment="目标企业/单位")
    city: Mapped[str | None] = mapped_column(String(60), default=None, comment="意向城市")
    status: Mapped[str] = mapped_column(
        String(20), default="todo", index=True,
        comment="todo待投递 / applied已投递 / viewed已查看 / interview面试 / offer录用 / rejected未通过 / archived归档",
    )
    source: Mapped[str] = mapped_column(String(20), default="manual", comment="manual手动 / recommend智能推荐 / notice公告 / gig兼职")
    notice_id: Mapped[int | None] = mapped_column(Integer, default=None, comment="关联的公告/兼职条目 ID")
    resume_filename: Mapped[str | None] = mapped_column(String(255), default=None, comment="投递所用简历文件名")
    note: Mapped[str | None] = mapped_column(String(500), default=None, comment="跟进备注")
    applied_at: Mapped[datetime | None] = mapped_column(DateTime, default=None, comment="实际投递时间（UTC）")
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc), onupdate=lambda: datetime.now(timezone.utc),
    )


class CareerJobPool(Base):
    """BossHunter 式智能投递岗位池（与 Java CareerJobPool / Flyway V6 对齐）。"""

    __tablename__ = "career_job_pool"
    __table_args__ = (
        Index("uk_pool_user_key", "user_id", "job_key", unique=True),
        Index("idx_pool_user_status", "user_id", "status"),
        Index("idx_pool_user_score", "user_id", "match_score"),
    )

    id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    user_id: Mapped[int] = mapped_column(Integer, comment="所属学生 users.id")
    platform_id: Mapped[int | None] = mapped_column(Integer, default=None)
    platform_name: Mapped[str] = mapped_column(String(80), default="BOSS直聘")
    job_key: Mapped[str] = mapped_column(String(60), comment="去重键")
    job_title: Mapped[str] = mapped_column(String(200))
    company: Mapped[str | None] = mapped_column(String(160), default=None)
    city: Mapped[str | None] = mapped_column(String(60), default=None)
    salary: Mapped[str | None] = mapped_column(String(80), default=None)
    job_url: Mapped[str | None] = mapped_column(String(600), default=None)
    jd_text: Mapped[str | None] = mapped_column(Text, default=None)
    source: Mapped[str] = mapped_column(String(20), default="manual", comment="feed/manual")
    source_name: Mapped[str | None] = mapped_column(String(120), default=None)
    prefilter_score: Mapped[int] = mapped_column(Integer, default=0, comment="关键词预筛分")
    match_score: Mapped[int] = mapped_column(Integer, default=0, comment="深度匹配分 0-100")
    score_reason: Mapped[str | None] = mapped_column(String(500), default=None)
    greeting: Mapped[str | None] = mapped_column(String(600), default=None)
    status: Mapped[str] = mapped_column(String(20), default="pending", comment="pending/queued/delivered/skipped")
    task_id: Mapped[int | None] = mapped_column(BigInteger, default=None)
    delivered_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc), onupdate=lambda: datetime.now(timezone.utc),
    )


class CareerDeliveryTask(Base):
    """智能投递任务（安全节奏配置 + 运行进度）。"""

    __tablename__ = "career_delivery_tasks"
    __table_args__ = (
        Index("idx_task_user", "user_id", "created_at"),
        Index("idx_task_due", "status", "next_run_at"),
    )

    id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    user_id: Mapped[int] = mapped_column(Integer)
    resume_id: Mapped[int | None] = mapped_column(Integer, default=None)
    resume_filename: Mapped[str | None] = mapped_column(String(255), default=None)
    keyword: Mapped[str | None] = mapped_column(String(120), default=None)
    city: Mapped[str | None] = mapped_column(String(60), default=None)
    platform_id: Mapped[int | None] = mapped_column(Integer, default=None)
    platform_name: Mapped[str | None] = mapped_column(String(80), default=None)
    speed_preset: Mapped[str] = mapped_column(String(20), default="balanced")
    interval_min_sec: Mapped[int] = mapped_column(Integer, default=20)
    interval_max_sec: Mapped[int] = mapped_column(Integer, default=45)
    round_size: Mapped[int] = mapped_column(Integer, default=4)
    round_gap_sec: Mapped[int] = mapped_column(Integer, default=90)
    daily_limit: Mapped[int] = mapped_column(Integer, default=40)
    target_count: Mapped[int] = mapped_column(Integer, default=10)
    time_start: Mapped[str] = mapped_column(String(5), default="08:00")
    time_end: Mapped[str] = mapped_column(String(5), default="22:00")
    browse_before_send: Mapped[int] = mapped_column(Integer, default=1)
    random_rest_pct: Mapped[int] = mapped_column(Integer, default=5)
    greeting_template: Mapped[str | None] = mapped_column(String(600), default=None)
    status: Mapped[str] = mapped_column(String(20), default="running", comment="running/paused/completed/stopped")
    total_count: Mapped[int] = mapped_column(Integer, default=0)
    delivered_count: Mapped[int] = mapped_column(Integer, default=0)
    failed_count: Mapped[int] = mapped_column(Integer, default=0)
    backoff_level: Mapped[int] = mapped_column(Integer, default=0)
    last_error: Mapped[str | None] = mapped_column(String(300), default=None)
    next_run_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    started_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    finished_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc), onupdate=lambda: datetime.now(timezone.utc),
    )


class CareerDeliveryItem(Base):
    """智能投递任务明细（每个岗位一条）。"""

    __tablename__ = "career_delivery_items"
    __table_args__ = (
        Index("idx_item_task_status", "task_id", "status", "order_no"),
        Index("idx_item_user", "user_id"),
    )

    id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    task_id: Mapped[int] = mapped_column(BigInteger)
    user_id: Mapped[int] = mapped_column(Integer)
    pool_id: Mapped[int | None] = mapped_column(BigInteger, default=None)
    platform_id: Mapped[int | None] = mapped_column(Integer, default=None)
    platform_name: Mapped[str | None] = mapped_column(String(80), default=None)
    job_key: Mapped[str] = mapped_column(String(60))
    job_title: Mapped[str] = mapped_column(String(200))
    company: Mapped[str | None] = mapped_column(String(160), default=None)
    city: Mapped[str | None] = mapped_column(String(60), default=None)
    salary: Mapped[str | None] = mapped_column(String(80), default=None)
    job_url: Mapped[str | None] = mapped_column(String(600), default=None)
    match_score: Mapped[int] = mapped_column(Integer, default=0)
    greeting: Mapped[str | None] = mapped_column(String(600), default=None)
    status: Mapped[str] = mapped_column(String(20), default="pending", comment="pending/delivered/failed/skipped")
    order_no: Mapped[int] = mapped_column(Integer, default=1)
    attempts: Mapped[int] = mapped_column(Integer, default=0)
    error: Mapped[str | None] = mapped_column(String(300), default=None)
    executed_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    application_id: Mapped[int | None] = mapped_column(Integer, default=None)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc), onupdate=lambda: datetime.now(timezone.utc),
    )


class CareerDeliveryLog(Base):
    """智能投递运行日志。"""

    __tablename__ = "career_delivery_logs"
    __table_args__ = (Index("idx_log_task", "task_id", "id"),)

    id: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=True)
    task_id: Mapped[int] = mapped_column(BigInteger)
    user_id: Mapped[int] = mapped_column(Integer)
    level: Mapped[str] = mapped_column(String(10), default="info")
    message: Mapped[str] = mapped_column(String(400))
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
