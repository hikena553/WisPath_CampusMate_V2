"""限流计数持久化（多 worker/重启不重置）

Revision ID: r1a2t3e4l5i6
Revises: e9f0a1b2c3d4
Create Date: 2026-12-14

"""
from alembic import op
import sqlalchemy as sa

revision = "r1a2t3e4l5i6"
down_revision = "e9f0a1b2c3d4"
branch_labels = None
depends_on = None

_TABLE = "rate_limit_hits"


def upgrade() -> None:
    bind = op.get_bind()
    inspector = sa.inspect(bind)
    if not inspector.has_table(_TABLE):
        op.create_table(
            _TABLE,
            sa.Column(
                "id",
                sa.BigInteger().with_variant(sa.Integer(), "sqlite"),
                primary_key=True,
            ),
            sa.Column("key", sa.String(length=128), nullable=False),
            sa.Column("ts", sa.Double(), nullable=False),
        )
        existing: set[str] = set()
    else:
        existing = {ix["name"] for ix in inspector.get_indexes(_TABLE)}

    if "ix_rate_limit_hits_key_ts" not in existing:
        op.create_index("ix_rate_limit_hits_key_ts", _TABLE, ["key", "ts"])
    if "ix_rate_limit_hits_ts" not in existing:
        op.create_index("ix_rate_limit_hits_ts", _TABLE, ["ts"])


def downgrade() -> None:
    bind = op.get_bind()
    inspector = sa.inspect(bind)
    if not inspector.has_table(_TABLE):
        return
    names = {ix["name"] for ix in inspector.get_indexes(_TABLE)}
    if "ix_rate_limit_hits_ts" in names:
        op.drop_index("ix_rate_limit_hits_ts", table_name=_TABLE)
    if "ix_rate_limit_hits_key_ts" in names:
        op.drop_index("ix_rate_limit_hits_key_ts", table_name=_TABLE)
    op.drop_table(_TABLE)
