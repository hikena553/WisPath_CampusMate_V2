"""关怀事项增加关怀方式

Revision ID: 7d2e4f6a8b1c
Revises: 9f3c1a7b2d4e
"""
from alembic import op
import sqlalchemy as sa

revision = "7d2e4f6a8b1c"
down_revision = "9f3c1a7b2d4e"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("care_events", sa.Column("care_method", sa.String(30), nullable=True))
    op.create_index("ix_care_events_care_method", "care_events", ["care_method"])


def downgrade() -> None:
    op.drop_index("ix_care_events_care_method", table_name="care_events")
    op.drop_column("care_events", "care_method")