"""交流社区圈子：圈主/成员/帖子归属

Revision ID: d7e8f9a0b1c2
Revises: c6d7e8f9a0b1
"""
from alembic import op
import sqlalchemy as sa

revision = "d7e8f9a0b1c2"
down_revision = "c6d7e8f9a0b1"
branch_labels = None
depends_on = None


def upgrade() -> None:
    insp = sa.inspect(op.get_bind())
    tables = set(insp.get_table_names())
    if "community_circles" not in tables:
        op.create_table(
            "community_circles",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column("name", sa.String(60), nullable=False, unique=True),
            sa.Column("description", sa.Text(), nullable=True),
            sa.Column("category", sa.String(20), nullable=False, server_default="学习"),
            sa.Column("owner_id", sa.Integer(), nullable=False),
            sa.Column("created_at", sa.DateTime(), nullable=False),
        )
        op.create_index("ix_community_circles_owner_id", "community_circles", ["owner_id"])

    if "community_circle_members" not in tables:
        op.create_table(
            "community_circle_members",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column("circle_id", sa.Integer(), sa.ForeignKey("community_circles.id"), nullable=False),
            sa.Column("user_id", sa.Integer(), nullable=False),
            sa.Column("role", sa.String(20), nullable=False, server_default="member"),
            sa.Column("joined_at", sa.DateTime(), nullable=False),
            sa.UniqueConstraint("circle_id", "user_id", name="uq_circle_member"),
        )
        op.create_index("ix_community_circle_members_circle_id", "community_circle_members", ["circle_id"])
        op.create_index("ix_community_circle_members_user_id", "community_circle_members", ["user_id"])

    post_cols = {c["name"] for c in insp.get_columns("community_posts")}
    if "circle_id" not in post_cols:
        op.add_column("community_posts", sa.Column("circle_id", sa.Integer(), nullable=True))
        op.create_index("ix_community_posts_circle_id", "community_posts", ["circle_id"])


def downgrade() -> None:
    insp = sa.inspect(op.get_bind())
    post_cols = {c["name"] for c in insp.get_columns("community_posts")}
    if "circle_id" in post_cols:
        op.drop_column("community_posts", "circle_id")
    tables = set(insp.get_table_names())
    if "community_circle_members" in tables:
        op.drop_table("community_circle_members")
    if "community_circles" in tables:
        op.drop_table("community_circles")