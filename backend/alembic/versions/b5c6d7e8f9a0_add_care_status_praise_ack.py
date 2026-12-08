"""关怀事项状态 + 激励确认

Revision ID: b5c6d7e8f9a0
Revises: f3a4b5c6d7e8
"""
from alembic import op
import sqlalchemy as sa

revision = "b5c6d7e8f9a0"
down_revision = "f3a4b5c6d7e8"
branch_labels = None
depends_on = None


def _columns(table: str) -> set[str]:
    insp = sa.inspect(op.get_bind())
    return {c["name"] for c in insp.get_columns(table)}


def upgrade() -> None:
    cols = _columns("care_events")
    if "status" not in cols:
        op.add_column("care_events", sa.Column("status", sa.String(20), nullable=False, server_default="pending"))
        op.create_index("ix_care_events_status", "care_events", ["status"])
    if "done_at" not in cols:
        op.add_column("care_events", sa.Column("done_at", sa.DateTime(), nullable=True))

    praise_cols = _columns("praise_records")
    if "acknowledged_at" not in praise_cols:
        op.add_column("praise_records", sa.Column("acknowledged_at", sa.DateTime(), nullable=True))


def downgrade() -> None:
    cols = _columns("care_events")
    if "done_at" in cols:
        op.drop_column("care_events", "done_at")
    if "status" in cols:
        op.drop_index("ix_care_events_status", table_name="care_events")
        op.drop_column("care_events", "status")
    praise_cols = _columns("praise_records")
    if "acknowledged_at" in praise_cols:
        op.drop_column("praise_records", "acknowledged_at")