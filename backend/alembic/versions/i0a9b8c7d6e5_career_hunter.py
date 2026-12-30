"""BossHunter 式智能投递：岗位池 / 投递任务 / 任务明细 / 运行日志

Revision ID: i0a9b8c7d6e5
Revises: h9f8e7d6c5b4
Create Date: 2026-12-27 18:00:00.000000
"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


revision: str = 'i0a9b8c7d6e5'
down_revision: Union[str, Sequence[str], None] = 'h9f8e7d6c5b4'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    inspector = sa.inspect(op.get_bind())
    tables = set(inspector.get_table_names())

    if "career_job_pool" not in tables:
        op.create_table(
            "career_job_pool",
            sa.Column("id", sa.BigInteger(), autoincrement=True, primary_key=True),
            sa.Column("user_id", sa.Integer(), nullable=False),
            sa.Column("platform_id", sa.Integer(), nullable=True),
            sa.Column("platform_name", sa.String(80), nullable=False, server_default="BOSS直聘"),
            sa.Column("job_key", sa.String(60), nullable=False),
            sa.Column("job_title", sa.String(200), nullable=False),
            sa.Column("company", sa.String(160), nullable=True),
            sa.Column("city", sa.String(60), nullable=True),
            sa.Column("salary", sa.String(80), nullable=True),
            sa.Column("job_url", sa.String(600), nullable=True),
            sa.Column("jd_text", sa.Text(), nullable=True),
            sa.Column("source", sa.String(20), nullable=False, server_default="manual"),
            sa.Column("source_name", sa.String(120), nullable=True),
            sa.Column("prefilter_score", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("match_score", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("score_reason", sa.String(500), nullable=True),
            sa.Column("greeting", sa.String(600), nullable=True),
            sa.Column("status", sa.String(20), nullable=False, server_default="pending"),
            sa.Column("task_id", sa.BigInteger(), nullable=True),
            sa.Column("delivered_at", sa.DateTime(), nullable=True),
            sa.Column("created_at", sa.DateTime(), nullable=False, server_default=sa.text("CURRENT_TIMESTAMP")),
            sa.Column("updated_at", sa.DateTime(), nullable=False, server_default=sa.text("CURRENT_TIMESTAMP")),
            sa.UniqueConstraint("user_id", "job_key", name="uk_pool_user_key"),
        )
        op.create_index("idx_pool_user_status", "career_job_pool", ["user_id", "status"])
        op.create_index("idx_pool_user_score", "career_job_pool", ["user_id", "match_score"])

    if "career_delivery_tasks" not in tables:
        op.create_table(
            "career_delivery_tasks",
            sa.Column("id", sa.BigInteger(), autoincrement=True, primary_key=True),
            sa.Column("user_id", sa.Integer(), nullable=False),
            sa.Column("resume_id", sa.Integer(), nullable=True),
            sa.Column("resume_filename", sa.String(255), nullable=True),
            sa.Column("keyword", sa.String(120), nullable=True),
            sa.Column("city", sa.String(60), nullable=True),
            sa.Column("platform_id", sa.Integer(), nullable=True),
            sa.Column("platform_name", sa.String(80), nullable=True),
            sa.Column("speed_preset", sa.String(20), nullable=False, server_default="balanced"),
            sa.Column("interval_min_sec", sa.Integer(), nullable=False, server_default="20"),
            sa.Column("interval_max_sec", sa.Integer(), nullable=False, server_default="45"),
            sa.Column("round_size", sa.Integer(), nullable=False, server_default="4"),
            sa.Column("round_gap_sec", sa.Integer(), nullable=False, server_default="90"),
            sa.Column("daily_limit", sa.Integer(), nullable=False, server_default="40"),
            sa.Column("target_count", sa.Integer(), nullable=False, server_default="10"),
            sa.Column("time_start", sa.String(5), nullable=False, server_default="08:00"),
            sa.Column("time_end", sa.String(5), nullable=False, server_default="22:00"),
            sa.Column("browse_before_send", sa.Boolean(), nullable=False, server_default=sa.text("1")),
            sa.Column("random_rest_pct", sa.Integer(), nullable=False, server_default="5"),
            sa.Column("greeting_template", sa.String(600), nullable=True),
            sa.Column("status", sa.String(20), nullable=False, server_default="running"),
            sa.Column("total_count", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("delivered_count", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("failed_count", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("backoff_level", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("last_error", sa.String(300), nullable=True),
            sa.Column("next_run_at", sa.DateTime(), nullable=True),
            sa.Column("started_at", sa.DateTime(), nullable=True),
            sa.Column("finished_at", sa.DateTime(), nullable=True),
            sa.Column("created_at", sa.DateTime(), nullable=False, server_default=sa.text("CURRENT_TIMESTAMP")),
            sa.Column("updated_at", sa.DateTime(), nullable=False, server_default=sa.text("CURRENT_TIMESTAMP")),
        )
        op.create_index("idx_task_user", "career_delivery_tasks", ["user_id", "created_at"])
        op.create_index("idx_task_due", "career_delivery_tasks", ["status", "next_run_at"])

    if "career_delivery_items" not in tables:
        op.create_table(
            "career_delivery_items",
            sa.Column("id", sa.BigInteger(), autoincrement=True, primary_key=True),
            sa.Column("task_id", sa.BigInteger(), nullable=False),
            sa.Column("user_id", sa.Integer(), nullable=False),
            sa.Column("pool_id", sa.BigInteger(), nullable=True),
            sa.Column("platform_id", sa.Integer(), nullable=True),
            sa.Column("platform_name", sa.String(80), nullable=True),
            sa.Column("job_key", sa.String(60), nullable=False),
            sa.Column("job_title", sa.String(200), nullable=False),
            sa.Column("company", sa.String(160), nullable=True),
            sa.Column("city", sa.String(60), nullable=True),
            sa.Column("salary", sa.String(80), nullable=True),
            sa.Column("job_url", sa.String(600), nullable=True),
            sa.Column("match_score", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("greeting", sa.String(600), nullable=True),
            sa.Column("status", sa.String(20), nullable=False, server_default="pending"),
            sa.Column("order_no", sa.Integer(), nullable=False, server_default="1"),
            sa.Column("attempts", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("error", sa.String(300), nullable=True),
            sa.Column("executed_at", sa.DateTime(), nullable=True),
            sa.Column("application_id", sa.Integer(), nullable=True),
            sa.Column("created_at", sa.DateTime(), nullable=False, server_default=sa.text("CURRENT_TIMESTAMP")),
            sa.Column("updated_at", sa.DateTime(), nullable=False, server_default=sa.text("CURRENT_TIMESTAMP")),
        )
        op.create_index("idx_item_task_status", "career_delivery_items", ["task_id", "status", "order_no"])
        op.create_index("idx_item_user", "career_delivery_items", ["user_id"])

    if "career_delivery_logs" not in tables:
        op.create_table(
            "career_delivery_logs",
            sa.Column("id", sa.BigInteger(), autoincrement=True, primary_key=True),
            sa.Column("task_id", sa.BigInteger(), nullable=False),
            sa.Column("user_id", sa.Integer(), nullable=False),
            sa.Column("level", sa.String(10), nullable=False, server_default="info"),
            sa.Column("message", sa.String(400), nullable=False),
            sa.Column("created_at", sa.DateTime(), nullable=False, server_default=sa.text("CURRENT_TIMESTAMP")),
        )
        op.create_index("idx_log_task", "career_delivery_logs", ["task_id", "id"])


def downgrade() -> None:
    for table in ("career_delivery_logs", "career_delivery_items", "career_delivery_tasks", "career_job_pool"):
        if table in set(sa.inspect(op.get_bind()).get_table_names()):
            op.drop_table(table)
