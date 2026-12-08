"""AI 工具调用审计 + RAG 引用来源

Revision ID: f3a4b5c6d7e8
Revises: e2f3a4b5c6d7
"""
from alembic import op
import sqlalchemy as sa

revision = "f3a4b5c6d7e8"
down_revision = "e2f3a4b5c6d7"
branch_labels = None
depends_on = None


def upgrade() -> None:
    conn = op.get_bind()
    insp = sa.inspect(conn)
    tables = set(insp.get_table_names())
    if "agent_tool_calls" not in tables:
        op.create_table(
            "agent_tool_calls",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column("conversation_id", sa.Integer(), nullable=True),
            sa.Column("user_id", sa.Integer(), sa.ForeignKey("users.id"), nullable=False),
            sa.Column("tool_name", sa.String(80), nullable=False),
            sa.Column("args_summary", sa.Text(), nullable=True),
            sa.Column("result_summary", sa.Text(), nullable=True),
            sa.Column("success", sa.Boolean(), nullable=False, server_default=sa.text("1")),
            sa.Column("duration_ms", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("created_at", sa.DateTime(), nullable=False),
        )
        op.create_index("ix_agent_tool_calls_conversation_id", "agent_tool_calls", ["conversation_id"])
        op.create_index("ix_agent_tool_calls_user_id", "agent_tool_calls", ["user_id"])
        op.create_index("ix_agent_tool_calls_tool_name", "agent_tool_calls", ["tool_name"])

    if "message_citations" not in tables:
        op.create_table(
            "message_citations",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column(
                "message_id",
                sa.Integer(),
                sa.ForeignKey("conversation_messages.id"),
                nullable=False,
            ),
            sa.Column("source_type", sa.String(20), nullable=False),
            sa.Column("source_id", sa.Integer(), nullable=True),
            sa.Column("title", sa.String(300), nullable=False, server_default=""),
            sa.Column("score", sa.Float(), nullable=True),
            sa.Column("url", sa.String(700), nullable=True),
            sa.Column("created_at", sa.DateTime(), nullable=False),
        )
        op.create_index("ix_message_citations_message_id", "message_citations", ["message_id"])


def downgrade() -> None:
    conn = op.get_bind()
    insp = sa.inspect(conn)
    tables = set(insp.get_table_names())
    if "message_citations" in tables:
        op.drop_table("message_citations")
    if "agent_tool_calls" in tables:
        op.drop_table("agent_tool_calls")