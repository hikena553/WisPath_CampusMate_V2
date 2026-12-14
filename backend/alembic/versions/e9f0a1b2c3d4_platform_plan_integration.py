"""学习计划接入外部平台数据 + 自测/游戏任务

Revision ID: e9f0a1b2c3d4
Revises: b2c3d4e5f6a8, b6d7e8f9g0h1
Create Date: 2026-12-13
"""
from alembic import op
import sqlalchemy as sa

revision = "e9f0a1b2c3d4"
down_revision = ("b2c3d4e5f6a8", "b6d7e8f9g0h1")
branch_labels = None
depends_on = None


def upgrade() -> None:
    # ---- 外部平台：学生自建 + 接入格式 ----
    op.add_column("external_platforms", sa.Column("owner_id", sa.Integer(), nullable=True))
    op.add_column("external_platforms", sa.Column("connector_key", sa.String(length=50), nullable=True))
    op.add_column(
        "external_platforms",
        sa.Column("data_mode", sa.String(length=20), nullable=False, server_default="manual"),
    )
    op.add_column(
        "external_platforms",
        sa.Column("metrics", sa.String(length=120), nullable=False, server_default="minutes"),
    )
    op.add_column(
        "external_platforms",
        sa.Column("is_custom", sa.Boolean(), nullable=False, server_default=sa.false()),
    )
    op.create_index("ix_external_platforms_owner_id", "external_platforms", ["owner_id"])

    # ---- 计划任务：类型 / 平台 / 指标 / 目标 ----
    op.add_column(
        "plan_tasks",
        sa.Column("kind", sa.String(length=20), nullable=False, server_default="study"),
    )
    op.add_column("plan_tasks", sa.Column("platform_id", sa.Integer(), nullable=True))
    op.add_column(
        "plan_tasks",
        sa.Column("metric", sa.String(length=20), nullable=False, server_default="minutes"),
    )
    op.add_column("plan_tasks", sa.Column("target_value", sa.Integer(), nullable=True))
    op.create_index("ix_plan_tasks_kind", "plan_tasks", ["kind"])
    op.create_index("ix_plan_tasks_platform_id", "plan_tasks", ["platform_id"])

    # ---- 非分钟进度：题数 / 得分 / 次数 / 自测结果 ----
    op.create_table(
        "plan_task_records",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column("student_id", sa.Integer(), nullable=False),
        sa.Column("task_id", sa.Integer(), sa.ForeignKey("plan_tasks.id"), nullable=False),
        sa.Column("platform_id", sa.Integer(), nullable=True),
        sa.Column("kind", sa.String(length=20), nullable=False, server_default="study"),
        sa.Column("metric", sa.String(length=20), nullable=False, server_default="count"),
        sa.Column("value", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("passed", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("note", sa.String(length=300), nullable=True),
        sa.Column("study_date", sa.Date(), nullable=False),
        sa.Column("created_at", sa.DateTime(), nullable=False),
    )
    op.create_index("ix_plan_task_records_student_id", "plan_task_records", ["student_id"])
    op.create_index("ix_plan_task_records_task_id", "plan_task_records", ["task_id"])
    op.create_index("ix_plan_task_records_platform_id", "plan_task_records", ["platform_id"])
    op.create_index("ix_plan_task_records_study_date", "plan_task_records", ["study_date"])


def downgrade() -> None:
    op.drop_index("ix_plan_task_records_study_date", table_name="plan_task_records")
    op.drop_index("ix_plan_task_records_platform_id", table_name="plan_task_records")
    op.drop_index("ix_plan_task_records_task_id", table_name="plan_task_records")
    op.drop_index("ix_plan_task_records_student_id", table_name="plan_task_records")
    op.drop_table("plan_task_records")

    op.drop_index("ix_plan_tasks_platform_id", table_name="plan_tasks")
    op.drop_index("ix_plan_tasks_kind", table_name="plan_tasks")
    op.drop_column("plan_tasks", "target_value")
    op.drop_column("plan_tasks", "metric")
    op.drop_column("plan_tasks", "platform_id")
    op.drop_column("plan_tasks", "kind")

    op.drop_index("ix_external_platforms_owner_id", table_name="external_platforms")
    op.drop_column("external_platforms", "is_custom")
    op.drop_column("external_platforms", "metrics")
    op.drop_column("external_platforms", "data_mode")
    op.drop_column("external_platforms", "connector_key")
    op.drop_column("external_platforms", "owner_id")
