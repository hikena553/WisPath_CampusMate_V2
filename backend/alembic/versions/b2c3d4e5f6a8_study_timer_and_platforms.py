"""番茄钟任务关联 / 自习字段 / 外部学习平台

Revision ID: b2c3d4e5f6a8
Revises: d4e5f6a7b8c9
Create Date: 2026-12-13
"""
from alembic import op
import sqlalchemy as sa

revision = "b2c3d4e5f6a8"
down_revision = "d4e5f6a7b8c9"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "external_platforms",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column("name", sa.String(length=100), nullable=False, unique=True),
        sa.Column("domain", sa.String(length=200), nullable=True),
        sa.Column("logo_url", sa.String(length=500), nullable=True),
        sa.Column("category", sa.String(length=30), nullable=False),
        sa.Column("deep_link", sa.String(length=500), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("requires_login", sa.Boolean(), nullable=False),
        sa.Column("enabled", sa.Boolean(), nullable=False),
        sa.Column("sort_order", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.Column("updated_at", sa.DateTime(), nullable=False),
    )
    op.create_index("ix_external_platforms_category", "external_platforms", ["category"])
    op.create_index("ix_external_platforms_enabled", "external_platforms", ["enabled"])

    op.add_column("study_sessions", sa.Column("plan_id", sa.Integer(), nullable=True))
    op.add_column("study_sessions", sa.Column("task_id", sa.Integer(), nullable=True))
    op.add_column("study_sessions", sa.Column("tag", sa.String(length=50), nullable=True))
    op.add_column(
        "study_sessions",
        sa.Column("source", sa.String(length=20), nullable=False, server_default="timer"),
    )
    op.add_column("study_sessions", sa.Column("platform_id", sa.Integer(), nullable=True))
    op.add_column(
        "study_sessions",
        sa.Column("strict", sa.Boolean(), nullable=False, server_default=sa.text("0")),
    )
    op.add_column(
        "study_sessions",
        sa.Column("interrupted", sa.Boolean(), nullable=False, server_default=sa.text("0")),
    )
    op.add_column("study_sessions", sa.Column("client_session_id", sa.String(length=64), nullable=True))
    op.add_column("study_sessions", sa.Column("checkin_id", sa.Integer(), nullable=True))
    op.create_index("ix_study_sessions_plan_id", "study_sessions", ["plan_id"])
    op.create_index("ix_study_sessions_task_id", "study_sessions", ["task_id"])
    op.create_index("ix_study_sessions_platform_id", "study_sessions", ["platform_id"])
    op.create_index(
        "ix_study_sessions_client_session_id",
        "study_sessions",
        ["client_session_id"],
        unique=True,
    )
    op.create_index(
        "ix_study_sessions_student_date_mode",
        "study_sessions",
        ["student_id", "study_date", "mode"],
    )
    op.create_index(
        "ix_study_sessions_student_task_date",
        "study_sessions",
        ["student_id", "task_id", "study_date"],
    )

    op.add_column(
        "plan_tasks",
        sa.Column("estimated_minutes", sa.Integer(), nullable=False, server_default="0"),
    )
    op.add_column(
        "plan_tasks",
        sa.Column("estimated_pomodoros", sa.Integer(), nullable=False, server_default="0"),
    )
    op.add_column("plan_tasks", sa.Column("tags", sa.String(length=200), nullable=True))

    op.add_column(
        "plan_checkins",
        sa.Column("source", sa.String(length=20), nullable=False, server_default="manual"),
    )
    op.add_column("plan_checkins", sa.Column("study_session_id", sa.Integer(), nullable=True))


def downgrade() -> None:
    op.drop_column("plan_checkins", "study_session_id")
    op.drop_column("plan_checkins", "source")
    op.drop_column("plan_tasks", "tags")
    op.drop_column("plan_tasks", "estimated_pomodoros")
    op.drop_column("plan_tasks", "estimated_minutes")
    op.drop_index("ix_study_sessions_student_task_date", table_name="study_sessions")
    op.drop_index("ix_study_sessions_student_date_mode", table_name="study_sessions")
    op.drop_index("ix_study_sessions_client_session_id", table_name="study_sessions")
    op.drop_index("ix_study_sessions_platform_id", table_name="study_sessions")
    op.drop_index("ix_study_sessions_task_id", table_name="study_sessions")
    op.drop_index("ix_study_sessions_plan_id", table_name="study_sessions")
    op.drop_column("study_sessions", "checkin_id")
    op.drop_column("study_sessions", "client_session_id")
    op.drop_column("study_sessions", "interrupted")
    op.drop_column("study_sessions", "strict")
    op.drop_column("study_sessions", "platform_id")
    op.drop_column("study_sessions", "source")
    op.drop_column("study_sessions", "tag")
    op.drop_column("study_sessions", "task_id")
    op.drop_column("study_sessions", "plan_id")
    op.drop_index("ix_external_platforms_enabled", table_name="external_platforms")
    op.drop_index("ix_external_platforms_category", table_name="external_platforms")
    op.drop_table("external_platforms")
