"""学生资料字段、资源学习记录、资讯审核、社群分享来源、向量模型标记

Revision ID: b1c2d3e4f5a6
Revises: a0b1c2d3e4f5
"""
from alembic import op
import sqlalchemy as sa

revision = "b1c2d3e4f5a6"
down_revision = "a0b1c2d3e4f5"
branch_labels = None
depends_on = None


def upgrade() -> None:
    # 学生资料
    op.add_column("users", sa.Column("major_id", sa.Integer(), nullable=True))
    op.add_column("users", sa.Column("grade", sa.String(20), nullable=True))
    op.add_column("users", sa.Column("education", sa.String(20), nullable=True, server_default="本科"))
    op.add_column("users", sa.Column("is_active", sa.Boolean(), nullable=False, server_default=sa.text("1")))
    op.add_column("users", sa.Column("last_active_at", sa.DateTime(), nullable=True))
    op.create_index("ix_users_major_id", "users", ["major_id"])
    op.create_index("ix_users_is_active", "users", ["is_active"])
    if op.get_bind().dialect.name != "sqlite":
        op.create_foreign_key("fk_users_major_id", "users", "majors", ["major_id"], ["id"])

    # 目标周期
    op.add_column("growth_goals", sa.Column("horizon", sa.String(10), nullable=False, server_default="long"))

    # 学习资源统计与学习记录
    op.add_column("study_resources", sa.Column("view_count", sa.Integer(), nullable=False, server_default=sa.text("0")))
    op.add_column("study_resources", sa.Column("download_count", sa.Integer(), nullable=False, server_default=sa.text("0")))
    op.add_column("study_resources", sa.Column("updated_at", sa.DateTime(), nullable=True, server_default=sa.text("CURRENT_TIMESTAMP")))
    op.create_table(
        "resource_views",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column("user_id", sa.Integer(), sa.ForeignKey("users.id"), nullable=False),
        sa.Column("item_type", sa.String(20), nullable=False),
        sa.Column("item_id", sa.Integer(), nullable=False),
        sa.Column("action", sa.String(20), nullable=False, server_default="view"),
        sa.Column("duration_seconds", sa.Integer(), nullable=False, server_default=sa.text("0")),
        sa.Column("created_at", sa.DateTime(), nullable=False, server_default=sa.text("CURRENT_TIMESTAMP")),
    )
    op.create_index("ix_resource_views_user_id", "resource_views", ["user_id"])
    op.create_index("ix_resource_views_item_type", "resource_views", ["item_type"])
    op.create_index("ix_resource_views_item_id", "resource_views", ["item_id"])
    op.create_index("ix_resource_views_created_at", "resource_views", ["created_at"])
    op.create_index("ix_resource_views_user_created", "resource_views", ["user_id", "created_at"])
    op.create_index("ix_resource_views_item", "resource_views", ["item_type", "item_id"])

    # 外部资讯审核
    op.add_column("external_feed_items", sa.Column("review_status", sa.String(20), nullable=False, server_default="approved"))
    op.add_column("external_feed_items", sa.Column("review_note", sa.String(200), nullable=True))
    op.create_index("ix_external_feed_items_review_status", "external_feed_items", ["review_status"])

    # 社群分享来源
    op.add_column("community_posts", sa.Column("shared_from_type", sa.String(20), nullable=True))
    op.add_column("community_posts", sa.Column("shared_from_id", sa.Integer(), nullable=True))
    op.create_index("ix_community_posts_shared_from_id", "community_posts", ["shared_from_id"])

    # 向量模型标记
    op.add_column("document_chunks", sa.Column("embedding_model", sa.String(100), nullable=True))


def downgrade() -> None:
    op.drop_column("document_chunks", "embedding_model")
    op.drop_index("ix_community_posts_shared_from_id", table_name="community_posts")
    op.drop_column("community_posts", "shared_from_id")
    op.drop_column("community_posts", "shared_from_type")
    op.drop_index("ix_external_feed_items_review_status", table_name="external_feed_items")
    op.drop_column("external_feed_items", "review_note")
    op.drop_column("external_feed_items", "review_status")
    op.drop_table("resource_views")
    op.drop_column("study_resources", "updated_at")
    op.drop_column("study_resources", "download_count")
    op.drop_column("study_resources", "view_count")
    op.drop_column("growth_goals", "horizon")
    if op.get_bind().dialect.name != "sqlite":
        op.drop_constraint("fk_users_major_id", "users", type_="foreignkey")
    op.drop_index("ix_users_is_active", table_name="users")
    op.drop_index("ix_users_major_id", table_name="users")
    op.drop_column("users", "last_active_at")
    op.drop_column("users", "is_active")
    op.drop_column("users", "education")
    op.drop_column("users", "grade")
    op.drop_column("users", "major_id")