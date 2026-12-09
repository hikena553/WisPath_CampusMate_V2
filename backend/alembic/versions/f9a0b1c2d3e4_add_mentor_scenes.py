"""AI 成长导师场景配置与提示词版本

Revision ID: f9a0b1c2d3e4
Revises: e8f9a0b1c2d3
"""
from alembic import op
import sqlalchemy as sa

revision = "f9a0b1c2d3e4"
down_revision = "e8f9a0b1c2d3"
branch_labels = None
depends_on = None

DEFAULTS = [
    ("plan", "学习规划", "结合画像制定阶段计划", "规", "#4d6bfe", "#eef2ff",
     "结合我的成长画像、课程和学习情况，帮我制定一份可执行的学习规划，并拆成阶段任务。"),
    ("major", "专业学习", "课程重点与学习路径", "专", "#16a34a", "#ecfdf3",
     "结合我的专业和本学期课程，帮我梳理专业学习重点、推荐学习资源，并给出每周安排。"),
    ("career", "就业升学", "就业/考研方向与准备", "职", "#d97706", "#fffaeb",
     "结合我的成长档案和成绩，帮我分析适合的就业或考研方向，并给出从现在开始的准备路线。"),
    ("competition", "竞赛论文", "机会筛选与准备步骤", "赛", "#7c5cff", "#f3efff",
     "根据我的技能和项目经历，帮我筛选适合的竞赛或论文机会，并给出准备步骤。"),
]


def upgrade() -> None:
    insp = sa.inspect(op.get_bind())
    tables = set(insp.get_table_names())
    if "mentor_scenes" not in tables:
        op.create_table(
            "mentor_scenes",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column("key", sa.String(30), nullable=False, unique=True),
            sa.Column("title", sa.String(50), nullable=False),
            sa.Column("description", sa.String(120), nullable=True),
            sa.Column("glyph", sa.String(4), nullable=False, server_default="导"),
            sa.Column("color", sa.String(20), nullable=False, server_default="#4d6bfe"),
            sa.Column("tint", sa.String(20), nullable=False, server_default="#eef2ff"),
            sa.Column("prompt", sa.Text(), nullable=False),
            sa.Column("knowledge_categories", sa.String(300), nullable=True),
            sa.Column("enabled", sa.Boolean(), nullable=False, server_default=sa.text("1")),
            sa.Column("sort_order", sa.Integer(), nullable=False, server_default="0"),
            sa.Column("version", sa.Integer(), nullable=False, server_default="1"),
            sa.Column("created_at", sa.DateTime(), nullable=False),
            sa.Column("updated_at", sa.DateTime(), nullable=False),
        )
        op.create_index("ix_mentor_scenes_enabled", "mentor_scenes", ["enabled"])

    if "mentor_prompt_versions" not in tables:
        op.create_table(
            "mentor_prompt_versions",
            sa.Column("id", sa.Integer(), primary_key=True),
            sa.Column("scene_id", sa.Integer(), sa.ForeignKey("mentor_scenes.id"), nullable=False),
            sa.Column("version", sa.Integer(), nullable=False, server_default="1"),
            sa.Column("prompt", sa.Text(), nullable=False),
            sa.Column("created_by", sa.Integer(), nullable=True),
            sa.Column("created_at", sa.DateTime(), nullable=False),
        )
        op.create_index("ix_mentor_prompt_versions_scene_id", "mentor_prompt_versions", ["scene_id"])


def downgrade() -> None:
    insp = sa.inspect(op.get_bind())
    tables = set(insp.get_table_names())
    if "mentor_prompt_versions" in tables:
        op.drop_table("mentor_prompt_versions")
    if "mentor_scenes" in tables:
        op.drop_table("mentor_scenes")