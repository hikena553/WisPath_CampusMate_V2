"""证书审核理由字段（通过必填，AI 直接通过时由 AI 生成）

Revision ID: m5n6p7q8r9s1
Revises: m5n6p7q8r9s0
Create Date: 2026-12-14
"""
from alembic import op
import sqlalchemy as sa

revision = "m5n6p7q8r9s1"
down_revision = "m5n6p7q8r9s0"
branch_labels = None
depends_on = None

_NEW_COLS = [
    sa.Column("review_note", sa.Text(), nullable=True),
    sa.Column("reviewed_by", sa.String(80), nullable=True),
    sa.Column("reviewed_at", sa.DateTime(), nullable=True),
]


def upgrade() -> None:
    bind = op.get_bind()
    inspector = sa.inspect(bind)
    if "certificates" not in inspector.get_table_names():
        return
    existing = {c["name"] for c in inspector.get_columns("certificates")}
    for col in _NEW_COLS:
        if col.name not in existing:
            op.add_column("certificates", col)


def downgrade() -> None:
    bind = op.get_bind()
    inspector = sa.inspect(bind)
    if "certificates" not in inspector.get_table_names():
        return
    existing = {c["name"] for c in inspector.get_columns("certificates")}
    for col in reversed(_NEW_COLS):
        if col.name in existing:
            op.drop_column("certificates", col.name)
