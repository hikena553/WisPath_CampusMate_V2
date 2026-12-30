"""资讯按单位归属：学校官网 / 企业官网 / 条目归属列

Revision ID: h9f8e7d6c5b4
Revises: g8e7f6d5c4b3
Create Date: 2026-12-27 12:00:00.000000

"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa


# revision identifiers, used by Alembic.
revision: str = 'h9f8e7d6c5b4'
down_revision: Union[str, Sequence[str], None] = 'g8e7f6d5c4b3'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    inspector = sa.inspect(op.get_bind())

    # 1) schools：学校官网首页 / 资讯列表页（多校分源入口）
    school_cols = {col["name"] for col in inspector.get_columns("schools")}
    if "website_url" not in school_cols:
        op.add_column(
            "schools",
            sa.Column("website_url", sa.String(length=500), nullable=True,
                      comment="学校官网首页 URL（通用资讯解析入口）"),
        )
    if "news_url" not in school_cols:
        op.add_column(
            "schools",
            sa.Column("news_url", sa.String(length=500), nullable=True,
                      comment="学校资讯/公告列表页 URL，空则直抓首页"),
        )

    # 2) users：企业官网地址（管理员后台维护，学生不用）
    user_cols = {col["name"] for col in inspector.get_columns("users")}
    if "website_url" not in user_cols:
        op.add_column(
            "users",
            sa.Column("website_url", sa.String(length=500), nullable=True,
                      comment="企业官网地址（企业账号，管理员维护）"),
        )

    # 3) campus_impression_items：资讯条目归属单位
    item_cols = {col["name"] for col in inspector.get_columns("campus_impression_items")}
    if "owner_type" not in item_cols:
        op.add_column(
            "campus_impression_items",
            sa.Column("owner_type", sa.String(length=10), nullable=True, index=True,
                      comment="归属类型：school / enterprise，旧数据 NULL 视为通用"),
        )
    if "owner_id" not in item_cols:
        op.add_column(
            "campus_impression_items",
            sa.Column("owner_id", sa.Integer(), nullable=True, index=True,
                      comment="归属 ID：school 为 school_id，enterprise 为 user_id"),
        )

    # 4) 旧数据回填：历史条目均来自内置绵城院（school id=1）
    op.execute(
        "UPDATE campus_impression_items SET owner_type = 'school', owner_id = 1 "
        "WHERE owner_type IS NULL"
    )

    # 5) 归属复合索引，便于按单位过滤
    indexes = {idx["name"] for idx in inspector.get_indexes("campus_impression_items")}
    if "ix_campus_items_owner" not in indexes:
        op.create_index(
            "ix_campus_items_owner", "campus_impression_items",
            ["owner_type", "owner_id"], unique=False,
        )


def downgrade() -> None:
    op.drop_index("ix_campus_items_owner", table_name="campus_impression_items")
    op.drop_column("campus_impression_items", "owner_id")
    op.drop_column("campus_impression_items", "owner_type")
    op.drop_column("users", "website_url")
    op.drop_column("schools", "news_url")
    op.drop_column("schools", "website_url")
