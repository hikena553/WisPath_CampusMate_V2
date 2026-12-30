"""就业投递：就业平台目录、投递记录与招考/兼职抓取源

Revision ID: a1c2e3f4b5d6
Revises: m5n6p7q8r9s1
Create Date: 2026-12-23

阶段一 · 简历与就业投递闭环的数据底座：

- job_platforms：就业平台目录（BOSS / 前程无忧 / 国聘 / 国家大学生就业服务平台 / 兼职平台），
  管理员启停、排序、维护入口与搜索深链模板；内置平台 is_builtin=1 不可删除；
- job_applications：学生投递记录（待投递 → 已投递 → 已查看 → 面试 → 录用/未通过/归档），
  平台名称做快照，平台删除后历史投递不丢；
- feed_sources：预置招考公告（source_type=career）与兼职外包（source_type=gig）公开源，
  复用既有抓取管线（POST /api/admin/feeds/refresh 仍由 Python 侧执行）。

整段可重入：表已存在 / 平台 code 已存在时跳过。
"""
from typing import Sequence, Union

import sqlalchemy as sa
from alembic import op


revision: str = 'a1c2e3f4b5d6'
down_revision: Union[str, Sequence[str], None] = 'm5n6p7q8r9s1'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


_BUILTIN_PLATFORMS = [
    # code, name, category, entry_url, search_url_template, domains
    ("boss", "BOSS直聘", "comprehensive", "https://www.zhipin.com/",
     "https://www.zhipin.com/web/geek/job?query={keyword}", ["zhipin.com"]),
    ("51job", "前程无忧", "comprehensive", "https://www.51job.com/",
     "https://we.51job.com/pc/search?keyword={keyword}", ["51job.com"]),
    ("iguopin", "国聘网", "soe", "https://www.iguopin.com/", None, ["iguopin.com"]),
    ("ncss", "国家大学生就业服务平台", "campus", "https://www.ncss.cn/", None, ["ncss.cn"]),
    ("nowcoder", "牛客网", "gig", "https://www.nowcoder.com/", None, ["nowcoder.com"]),
    ("zbj", "猪八戒网", "gig", "https://www.zbj.com/", None, ["zbj.com"]),
    ("codemart", "码市", "gig", "https://codemart.com/", None, ["codemart.com"]),
    ("proginn", "程序员客栈", "gig", "https://www.proginn.com/", None, ["proginn.com"]),
]

_BUILTIN_FEED_SOURCES = [
    # name, kind, source_type, url, base_url, feed_key, per_page, sort_order
    ("国聘网 · 招聘动态", "html", "career", "https://www.iguopin.com/", "https://www.iguopin.com/", "career_iguopin", 15, 1),
    ("国家大学生就业服务平台", "html", "career", "https://www.ncss.cn/", "https://www.ncss.cn/", "career_ncss", 15, 2),
    ("猪八戒网 · 任务大厅", "html", "gig", "https://www.zbj.com/", "https://www.zbj.com/", "gig_zbj", 15, 1),
    ("码市 · 外包任务", "html", "gig", "https://codemart.com/", "https://codemart.com/", "gig_codemart", 15, 2),
    ("程序员客栈 · 远程任务", "html", "gig", "https://www.proginn.com/", "https://www.proginn.com/", "gig_proginn", 15, 3),
    ("牛客网 · 求职交流", "html", "gig", "https://www.nowcoder.com/", "https://www.nowcoder.com/", "gig_nowcoder", 15, 4),
]


def upgrade() -> None:
    inspector = sa.inspect(op.get_bind())
    _is_mysql = op.get_bind().dialect.name == "mysql"
    _ts = "UTC_TIMESTAMP()" if _is_mysql else "CURRENT_TIMESTAMP"
    _insert = "INSERT IGNORE" if _is_mysql else "INSERT OR IGNORE"

    if not inspector.has_table("job_platforms"):
        op.create_table(
            "job_platforms",
            sa.Column("id", sa.Integer(), nullable=False),
            sa.Column("code", sa.String(length=40), nullable=False),
            sa.Column("name", sa.String(length=80), nullable=False),
            sa.Column("category", sa.String(length=30), nullable=False, server_default="comprehensive"),
            sa.Column("entry_url", sa.String(length=500), nullable=False),
            sa.Column("search_url_template", sa.String(length=500), nullable=True),
            sa.Column("domains", sa.JSON(), nullable=True),
            sa.Column("enabled", sa.Boolean(), nullable=False, server_default=sa.text("1")),
            sa.Column("sort_order", sa.Integer(), nullable=False, server_default=sa.text("0")),
            sa.Column("adapter", sa.String(length=30), nullable=False, server_default="semi_auto"),
            sa.Column("is_builtin", sa.Boolean(), nullable=False, server_default=sa.text("0")),
            sa.Column("remark", sa.String(length=200), nullable=True),
            sa.Column("created_at", sa.DateTime(), nullable=True),
            sa.Column("updated_at", sa.DateTime(), nullable=True),
            sa.PrimaryKeyConstraint("id"),
            sa.UniqueConstraint("code", name="uq_job_platforms_code"),
        )
        op.create_index("ix_job_platforms_code", "job_platforms", ["code"], unique=True)
        op.create_index("ix_job_platforms_category", "job_platforms", ["category"])
        op.create_index("ix_job_platforms_enabled", "job_platforms", ["enabled"])

    if not inspector.has_table("job_applications"):
        op.create_table(
            "job_applications",
            sa.Column("id", sa.Integer(), nullable=False),
            sa.Column("user_id", sa.Integer(), nullable=False),
            sa.Column("platform_id", sa.Integer(), nullable=True),
            sa.Column("platform_name", sa.String(length=80), nullable=False),
            sa.Column("job_key", sa.String(length=60), nullable=True),
            sa.Column("job_title", sa.String(length=120), nullable=False),
            sa.Column("company", sa.String(length=120), nullable=True),
            sa.Column("city", sa.String(length=60), nullable=True),
            sa.Column("status", sa.String(length=20), nullable=False, server_default="todo"),
            sa.Column("source", sa.String(length=20), nullable=False, server_default="manual"),
            sa.Column("notice_id", sa.Integer(), nullable=True),
            sa.Column("resume_filename", sa.String(length=255), nullable=True),
            sa.Column("note", sa.String(length=500), nullable=True),
            sa.Column("applied_at", sa.DateTime(), nullable=True),
            sa.Column("created_at", sa.DateTime(), nullable=True),
            sa.Column("updated_at", sa.DateTime(), nullable=True),
            sa.PrimaryKeyConstraint("id"),
        )
        op.create_index("ix_job_applications_user_id", "job_applications", ["user_id"])
        op.create_index("ix_job_applications_status", "job_applications", ["status"])
        op.create_index("ix_job_applications_user_status", "job_applications", ["user_id", "status"])
        op.create_index("ix_job_applications_user_created", "job_applications", ["user_id", "created_at"])

    conn = op.get_bind()
    # 预置内置就业平台（INSERT IGNORE 兼容可重入）
    for code, name, category, entry_url, search_tpl, domains in _BUILTIN_PLATFORMS:
        conn.execute(
            sa.text(
                f"{_insert} INTO job_platforms "
                "(code, name, category, entry_url, search_url_template, domains, enabled, sort_order, adapter, is_builtin, remark, created_at, updated_at) "
                f"VALUES (:code, :name, :category, :entry_url, :search_tpl, :domains, 1, :sort_order, 'semi_auto', 1, :remark, {_ts}, {_ts})"
            ),
            {
                "code": code,
                "name": name,
                "category": category,
                "entry_url": entry_url,
                "search_tpl": search_tpl,
                "domains": None if not domains else __import__("json").dumps(domains, ensure_ascii=False),
                "sort_order": 10,
                "remark": "内置平台 · 半自动投递（生成简历 + 跳转 + 记录状态）",
            },
        )

    if inspector.has_table("feed_sources"):
        for name, kind, source_type, url, base_url, feed_key, per_page, sort_order in _BUILTIN_FEED_SOURCES:
            exists = conn.execute(
                sa.text("SELECT id FROM feed_sources WHERE kind = :kind AND url = :url LIMIT 1"),
                {"kind": kind, "url": url},
            ).first()
            if exists:
                continue
            conn.execute(
                sa.text(
                    "INSERT INTO feed_sources "
                    "(name, kind, source_type, feed_key, url, base_url, per_page, date_only, is_builtin, enabled, sort_order, created_at, updated_at) "
                    "VALUES (:name, :kind, :source_type, :feed_key, :url, :base_url, :per_page, 0, 1, 1, :sort_order, {ts}, {ts})".format(ts=_ts),
                ),
                {
                    "name": name,
                    "kind": kind,
                    "source_type": source_type,
                    "feed_key": feed_key,
                    "url": url,
                    "base_url": base_url,
                    "per_page": per_page,
                    "sort_order": sort_order,
                },
            )


def downgrade() -> None:
    inspector = sa.inspect(op.get_bind())
    if inspector.has_table("feed_sources"):
        for s in _BUILTIN_FEED_SOURCES:
            op.execute(
                sa.text("DELETE FROM feed_sources WHERE feed_key = :feed_key AND is_builtin = 1")
                .bindparams(feed_key=s[5])
            )
    if inspector.has_table("job_applications"):
        op.drop_table("job_applications")
    if inspector.has_table("job_platforms"):
        op.drop_table("job_platforms")
