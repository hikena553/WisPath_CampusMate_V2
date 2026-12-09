"""学习资源：专业课程 / 学习资料 / 时政信息

Revision ID: e8f9a0b1c2d3
Revises: d7e8f9a0b1c2
"""
from alembic import op
import sqlalchemy as sa

revision = "e8f9a0b1c2d3"
down_revision = "d7e8f9a0b1c2"
branch_labels = None
depends_on = None


def upgrade() -> None:
    insp = sa.inspect(op.get_bind())
    if "study_resources" in insp.get_table_names():
        return
    op.create_table(
        "study_resources",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column("title", sa.String(200), nullable=False),
        sa.Column("category", sa.String(30), nullable=False, server_default="学习资料"),
        sa.Column("resource_type", sa.String(20), nullable=False, server_default="link"),
        sa.Column("course_id", sa.Integer(), sa.ForeignKey("courses.id"), nullable=True),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("file_url", sa.String(700), nullable=True),
        sa.Column("link_url", sa.String(700), nullable=True),
        sa.Column("cover_url", sa.String(700), nullable=True),
        sa.Column("status", sa.String(20), nullable=False, server_default="published"),
        sa.Column("uploaded_by", sa.Integer(), nullable=True),
        sa.Column("created_at", sa.DateTime(), nullable=False),
    )
    op.create_index("ix_study_resources_category", "study_resources", ["category"])
    op.create_index("ix_study_resources_course_id", "study_resources", ["course_id"])
    op.create_index("ix_study_resources_status", "study_resources", ["status"])


def downgrade() -> None:
    insp = sa.inspect(op.get_bind())
    if "study_resources" in insp.get_table_names():
        op.drop_table("study_resources")