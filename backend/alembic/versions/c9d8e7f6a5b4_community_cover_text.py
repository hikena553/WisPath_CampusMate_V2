"""community post cover text

Revision ID: c9d8e7f6a5b4
Revises: 7d2e4f6a8b1c
Create Date: 2026-12-11 10:00:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


# revision identifiers, used by Alembic.
revision: str = 'c9d8e7f6a5b4'
down_revision: Union[str, Sequence[str], None] = '7d2e4f6a8b1c'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    """帖子文字封面：允许作者自定义封面展示的那句话；为空时前端取正文首段。

    可重入：部分环境可能已手工补过列，按实际结构判断后再执行。
    """
    inspector = sa.inspect(op.get_bind())
    columns = {col["name"] for col in inspector.get_columns("community_posts")}
    if "cover_text" not in columns:
        op.add_column(
            "community_posts",
            sa.Column(
                "cover_text",
                sa.String(length=120),
                nullable=True,
                comment="文字封面自定义文案；为空时取正文首段",
            ),
        )


def downgrade() -> None:
    inspector = sa.inspect(op.get_bind())
    columns = {col["name"] for col in inspector.get_columns("community_posts")}
    if "cover_text" in columns:
        op.drop_column("community_posts", "cover_text")