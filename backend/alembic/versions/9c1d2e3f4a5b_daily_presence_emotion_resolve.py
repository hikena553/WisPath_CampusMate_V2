"""每日上线出勤 + 情绪回收站（已消化状态）

Revision ID: 9c1d2e3f4a5b
Revises: f3a9c2e7d801
Create Date: 2026-12-13
"""
from alembic import op
import sqlalchemy as sa

revision = "9c1d2e3f4a5b"
down_revision = "f3a9c2e7d801"
branch_labels = None
depends_on = None


def upgrade() -> None:
    # 每日上线出勤：独立于 plan_checkins，删计划不影响连续天数
    op.create_table(
        "daily_presences",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column("student_id", sa.Integer(), nullable=False),
        sa.Column("check_date", sa.Date(), nullable=False),
        sa.Column("source", sa.String(length=20), nullable=True),
        sa.Column("created_at", sa.DateTime(), nullable=True),
        sa.UniqueConstraint("student_id", "check_date", name="uq_daily_presence_student_date"),
    )
    op.create_index("ix_daily_presences_student_id", "daily_presences", ["student_id"])
    op.create_index("ix_daily_presences_check_date", "daily_presences", ["check_date"])

    # 情绪回收站：已消化时间 + 按用户/状态查询的索引
    op.add_column("emotion_records", sa.Column("resolved_at", sa.DateTime(), nullable=True))
    op.create_index(
        "ix_emotion_records_user_resolved", "emotion_records", ["user_id", "resolved_at"]
    )


def downgrade() -> None:
    op.drop_index("ix_emotion_records_user_resolved", table_name="emotion_records")
    op.drop_column("emotion_records", "resolved_at")
    op.drop_index("ix_daily_presences_check_date", table_name="daily_presences")
    op.drop_index("ix_daily_presences_student_id", table_name="daily_presences")
    op.drop_table("daily_presences")
