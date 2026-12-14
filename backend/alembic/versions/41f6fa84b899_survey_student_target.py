"""匿名问卷：评价对象改为学生，支持分院/具体学生

Revision ID: 41f6fa84b899
Revises: c9d8e7f6a5b4
Create Date: 2026-12-11
"""
from alembic import op
import sqlalchemy as sa

revision = "41f6fa84b899"
down_revision = "c9d8e7f6a5b4"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("peer_surveys", sa.Column("target_scope", sa.String(length=16), nullable=True))
    op.add_column("peer_surveys", sa.Column("target_id", sa.Integer(), nullable=True))
    op.add_column("peer_surveys", sa.Column("target_name", sa.String(length=200), nullable=True))
    op.add_column("peer_surveys", sa.Column("scale_hint", sa.String(length=200), nullable=True))
    op.create_index("ix_peer_surveys_target_scope", "peer_surveys", ["target_scope"])
    op.create_index("ix_peer_surveys_target_id", "peer_surveys", ["target_id"])


def downgrade() -> None:
    op.drop_index("ix_peer_surveys_target_id", table_name="peer_surveys")
    op.drop_index("ix_peer_surveys_target_scope", table_name="peer_surveys")
    op.drop_column("peer_surveys", "scale_hint")
    op.drop_column("peer_surveys", "target_name")
    op.drop_column("peer_surveys", "target_id")
    op.drop_column("peer_surveys", "target_scope")