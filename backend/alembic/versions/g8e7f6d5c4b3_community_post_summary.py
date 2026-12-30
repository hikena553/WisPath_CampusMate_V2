"""交流社区帖子预生成摘要与 AI 标记

- community_posts 增加 summary（预生成摘要）与 summary_ai（是否 AI 生成）；
- 与 Java Flyway V4 共用同一库，两边均按「列不存在才加」幂等执行。

Revision ID: g8e7f6d5c4b3
Revises: f7e6d5c4b3a2
"""
from alembic import op
import sqlalchemy as sa


revision = 'g8e7f6d5c4b3'
down_revision = 'f7e6d5c4b3a2'
branch_labels = None
depends_on = None


def upgrade() -> None:
    bind = op.get_bind()
    cols = {c['name'] for c in sa.inspect(bind).get_columns('community_posts')}
    if 'summary' not in cols:
        op.add_column('community_posts', sa.Column(
            'summary', sa.String(length=640), nullable=True,
            comment='预生成摘要（抓原文生成或本地抽取，失败时兜底）',
        ))
    if 'summary_ai' not in cols:
        op.add_column('community_posts', sa.Column(
            'summary_ai', sa.Boolean(), nullable=False, server_default=sa.text('0'),
            comment='摘要是否由 AI 生成',
        ))


def downgrade() -> None:
    bind = op.get_bind()
    cols = {c['name'] for c in sa.inspect(bind).get_columns('community_posts')}
    if 'summary_ai' in cols:
        op.drop_column('community_posts', 'summary_ai')
    if 'summary' in cols:
        op.drop_column('community_posts', 'summary')
