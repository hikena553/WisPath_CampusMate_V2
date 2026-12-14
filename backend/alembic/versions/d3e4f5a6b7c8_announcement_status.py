"""公告状态：已发布 / 已撤回

Revision ID: d3e4f5a6b7c8
Revises: c2d3e4f5a6b7
"""
from alembic import op
import sqlalchemy as sa

revision = "d3e4f5a6b7c8"
down_revision = "c2d3e4f5a6b7"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column(
        "teacher_announcements",
        sa.Column(
            "status",
            sa.String(20),
            nullable=False,
            server_default="published",
            comment="published=已发布 / withdrawn=已撤回",
        ),
    )
    op.create_index(
        "ix_teacher_announcements_status",
        "teacher_announcements",
        ["status"],
    )


def downgrade() -> None:
    op.drop_index("ix_teacher_announcements_status", table_name="teacher_announcements")
    op.drop_column("teacher_announcements", "status")