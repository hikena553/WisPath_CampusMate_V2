"""Agent 配置：增加主控分派关键词

Revision ID: f3a9c2e7d801
Revises: 41f6fa84b899
Create Date: 2026-12-12
"""
from alembic import op
import sqlalchemy as sa

revision = "f3a9c2e7d801"
down_revision = "41f6fa84b899"
branch_labels = None
depends_on = None

_KEYWORDS = {
    "planner": "计划,规划,目标,任务,学习安排,阶段,拆解,周计划",
    "resource": "资源,资料,课程,教材,书,视频,教程,网站,推荐学习,收藏",
    "career": "就业,考研,考公,公务员,实习,简历,面试,职业,方向,岗位,升学",
    "growth": "成长,完成情况,完成率,进度,状态,反馈,打卡,坚持,效率",
}


def upgrade() -> None:
    op.add_column(
        "agent_definitions",
        sa.Column("trigger_keywords", sa.String(length=500), nullable=True),
    )
    conn = op.get_bind()
    for code, words in _KEYWORDS.items():
        conn.execute(
            sa.text(
                "UPDATE agent_definitions SET trigger_keywords = :words WHERE code = :code"
            ),
            {"words": words, "code": code},
        )


def downgrade() -> None:
    op.drop_column("agent_definitions", "trigger_keywords")
