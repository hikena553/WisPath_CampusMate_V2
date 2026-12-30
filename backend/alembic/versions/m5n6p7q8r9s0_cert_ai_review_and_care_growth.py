"""证书 AI 预审字段 + 成长档案关怀类型

Revision ID: m5n6p7q8r9s0
Revises: r1a2t3e4l5i6
Create Date: 2026-12-14

- certificates.ai_review：AI 预审意见（JSON 文本）
- growth_records.type 枚举扩展 care（MySQL 需 ALTER ENUM；SQLite 为 VARCHAR 无需变更）
"""
from alembic import op
import sqlalchemy as sa

revision = "m5n6p7q8r9s0"
down_revision = "r1a2t3e4l5i6"
branch_labels = None
depends_on = None

_GROWTH_TYPES = ["honor", "competition", "practice", "paper", "achievement", "care"]


def upgrade() -> None:
    bind = op.get_bind()
    inspector = sa.inspect(bind)

    if "certificates" in inspector.get_table_names():
        cols = {c["name"] for c in inspector.get_columns("certificates")}
        if "ai_review" not in cols:
            op.add_column("certificates", sa.Column("ai_review", sa.Text(), nullable=True))

    # MySQL 枚举列需显式 ALTER；SQLite 走 VARCHAR 存储，无需处理
    if bind.dialect.name == "mysql" and "growth_records" in inspector.get_table_names():
        existing = sa.Enum(*_GROWTH_TYPES[:-1], name="recordtype_old")
        target = sa.Enum(*_GROWTH_TYPES, name="recordtype_v2")
        op.alter_column(
            "growth_records", "type",
            type_=target, existing_type=existing, existing_nullable=False,
        )


def downgrade() -> None:
    bind = op.get_bind()
    if bind.dialect.name == "mysql":
        target = sa.Enum(*_GROWTH_TYPES[:-1], name="recordtype_old")
        op.alter_column("growth_records", "type", type_=target, existing_type=target, existing_nullable=False)
    cols = {c["name"] for c in sa.inspect(bind).get_columns("certificates")}
    if "ai_review" in cols:
        op.drop_column("certificates", "ai_review")
