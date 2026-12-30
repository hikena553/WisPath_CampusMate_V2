"""情绪树洞升级：情绪记录增加触发事件标签 trigger_tag

Revision ID: c3e4f5a6b7c8
Revises: b2d3e4f5a6c7
Create Date: 2026-12-23

阶段二（情绪 × 生活习性 × 实时关怀）：
- emotion_records 增加 trigger_tag（学习压力 study / 人际 relation / 睡眠 sleep / 家庭 family / 其他 other），
  供情绪节律报告做触发因素统计；可空，历史数据不受影响。
"""
from typing import Sequence, Union

import sqlalchemy as sa
from alembic import op


revision: str = 'c3e4f5a6b7c8'
down_revision: Union[str, Sequence[str], None] = 'b2d3e4f5a6c7'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def _columns(conn, table: str) -> set[str]:
    inspector = sa.inspect(conn)
    if not inspector.has_table(table):
        return set()
    return {c["name"] for c in inspector.get_columns(table)}


def upgrade() -> None:
    conn = op.get_bind()
    if not _columns(conn, "emotion_records"):
        return
    if "trigger_tag" not in _columns(conn, "emotion_records"):
        op.add_column(
            "emotion_records",
            sa.Column("trigger_tag", sa.String(length=30), nullable=True, comment="情绪触发事件标签"),
        )


def downgrade() -> None:
    conn = op.get_bind()
    if "trigger_tag" in _columns(conn, "emotion_records"):
        op.drop_column("emotion_records", "trigger_tag")
