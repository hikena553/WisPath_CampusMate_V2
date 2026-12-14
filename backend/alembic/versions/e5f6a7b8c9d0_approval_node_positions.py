"""审批流程节点画布坐标

Revision ID: e5f6a7b8c9d0
Revises: d3e4f5a6b7c8
"""
from alembic import op
import sqlalchemy as sa

revision = "e5f6a7b8c9d0"
down_revision = "d3e4f5a6b7c8"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("approval_flow_nodes", sa.Column("pos_x", sa.Integer(), nullable=True))
    op.add_column("approval_flow_nodes", sa.Column("pos_y", sa.Integer(), nullable=True))


def downgrade() -> None:
    op.drop_column("approval_flow_nodes", "pos_y")
    op.drop_column("approval_flow_nodes", "pos_x")