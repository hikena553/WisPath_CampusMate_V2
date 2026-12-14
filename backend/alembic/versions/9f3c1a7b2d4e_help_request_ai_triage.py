"""学生求助 AI 分诊字段

Revision ID: 9f3c1a7b2d4e
Revises: e5f6a7b8c9d0
"""
from alembic import op
import sqlalchemy as sa

revision = "9f3c1a7b2d4e"
down_revision = "e5f6a7b8c9d0"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("help_requests", sa.Column("ai_level", sa.String(20), nullable=True))
    op.add_column("help_requests", sa.Column("ai_reason", sa.Text(), nullable=True))
    op.add_column(
        "help_requests",
        sa.Column("ai_handled", sa.Boolean(), nullable=False, server_default=sa.text("0")),
    )
    op.create_index("ix_help_requests_ai_level", "help_requests", ["ai_level"])


def downgrade() -> None:
    op.drop_index("ix_help_requests_ai_level", table_name="help_requests")
    op.drop_column("help_requests", "ai_handled")
    op.drop_column("help_requests", "ai_reason")
    op.drop_column("help_requests", "ai_level")