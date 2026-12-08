"""通用审批引擎：流程 / 节点 / 实例 / 步骤

Revision ID: c6d7e8f9a0b1
Revises: b5c6d7e8f9a0
"""
from alembic import op
import sqlalchemy as sa

revision = "c6d7e8f9a0b1"
down_revision = "b5c6d7e8f9a0"
branch_labels = None
depends_on = None


def upgrade() -> None:
    insp = sa.inspect(op.get_bind())
    tables = set(insp.get_table_names())
    if "approval_flows" not in tables:
        op.create_table(
            "approval_flows",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column("business_type", sa.String(20), nullable=False),
            sa.Column("name", sa.String(100), nullable=False, server_default="默认流程"),
            sa.Column("enabled", sa.Boolean(), nullable=False, server_default=sa.text("1")),
            sa.Column("created_at", sa.DateTime(), nullable=False),
        )
        op.create_index("ix_approval_flows_business_type", "approval_flows", ["business_type"])

    if "approval_flow_nodes" not in tables:
        op.create_table(
            "approval_flow_nodes",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column("flow_id", sa.Integer(), sa.ForeignKey("approval_flows.id"), nullable=False),
            sa.Column("seq", sa.Integer(), nullable=False, server_default="1"),
            sa.Column("name", sa.String(100), nullable=False, server_default="审批"),
            sa.Column("approver_type", sa.String(20), nullable=False, server_default="tutor"),
            sa.Column("approver_id", sa.Integer(), nullable=True),
            sa.Column("approver_role", sa.String(20), nullable=True),
            sa.Column("mode", sa.String(10), nullable=False, server_default="any"),
            sa.UniqueConstraint("flow_id", "seq", name="uq_approval_node_seq"),
        )
        op.create_index("ix_approval_flow_nodes_flow_id", "approval_flow_nodes", ["flow_id"])

    if "approval_instances" not in tables:
        op.create_table(
            "approval_instances",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column("business_type", sa.String(20), nullable=False),
            sa.Column("business_id", sa.Integer(), nullable=False),
            sa.Column("applicant_id", sa.Integer(), nullable=False),
            sa.Column("flow_id", sa.Integer(), sa.ForeignKey("approval_flows.id"), nullable=False),
            sa.Column("current_seq", sa.Integer(), nullable=False, server_default="1"),
            sa.Column("status", sa.String(20), nullable=False, server_default="pending"),
            sa.Column("created_at", sa.DateTime(), nullable=False),
            sa.Column("updated_at", sa.DateTime(), nullable=False),
            sa.UniqueConstraint("business_type", "business_id", name="uq_approval_business"),
        )
        op.create_index("ix_approval_instances_business_type", "approval_instances", ["business_type"])
        op.create_index("ix_approval_instances_business_id", "approval_instances", ["business_id"])
        op.create_index("ix_approval_instances_applicant_id", "approval_instances", ["applicant_id"])
        op.create_index("ix_approval_instances_status", "approval_instances", ["status"])

    if "approval_steps" not in tables:
        op.create_table(
            "approval_steps",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column("instance_id", sa.Integer(), sa.ForeignKey("approval_instances.id"), nullable=False),
            sa.Column("node_id", sa.Integer(), sa.ForeignKey("approval_flow_nodes.id"), nullable=False),
            sa.Column("approver_id", sa.Integer(), nullable=False),
            sa.Column("action", sa.String(20), nullable=False, server_default="approved"),
            sa.Column("comment", sa.Text(), nullable=True),
            sa.Column("acted_at", sa.DateTime(), nullable=False),
            sa.UniqueConstraint("instance_id", "node_id", "approver_id", name="uq_approval_step"),
        )
        op.create_index("ix_approval_steps_instance_id", "approval_steps", ["instance_id"])
        op.create_index("ix_approval_steps_approver_id", "approval_steps", ["approver_id"])


def downgrade() -> None:
    insp = sa.inspect(op.get_bind())
    tables = set(insp.get_table_names())
    for table in ("approval_steps", "approval_instances", "approval_flow_nodes", "approval_flows"):
        if table in tables:
            op.drop_table(table)