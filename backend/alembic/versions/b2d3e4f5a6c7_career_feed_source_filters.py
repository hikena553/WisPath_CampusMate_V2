"""就业资讯源质量治理：为 career/gig 内置源补充关键词过滤，清理导航类噪声条目

Revision ID: b2d3e4f5a6c7
Revises: a1c2e3f4b5d6
Create Date: 2026-12-23

背景：招聘/兼职站点首页多为导航或栏目入口，通用网页解析会把「京ICP备…」「全国大学生创业服务网」
这类站点导航当成资讯条目。这里给内置源设置 filter_kw（仅保留标题命中关键词的条目），
并删除此前已入库的导航噪声（仅限未命中关键词的 career/gig 条目）。
"""
from typing import Sequence, Union

import json

import sqlalchemy as sa
from alembic import op


revision: str = 'b2d3e4f5a6c7'
down_revision: Union[str, Sequence[str], None] = 'a1c2e3f4b5d6'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


_CAREER_KW = [
    "招聘", "公告", "招考", "考试", "报名", "录用", "面试", "笔试",
    "事业单位", "国企", "央企", "选调", "公务员", "岗位", "应届",
]
_GIG_KW = ["兼职", "接单", "外包", "悬赏", "任务", "远程", "众包", "自由职业"]


def upgrade() -> None:
    conn = op.get_bind()
    inspector = sa.inspect(conn)
    if not inspector.has_table("feed_sources"):
        return

    conn.execute(
        sa.text("UPDATE feed_sources SET filter_kw = :kw WHERE source_type = 'career' AND is_builtin = 1")
        .bindparams(kw=json.dumps(_CAREER_KW, ensure_ascii=False))
    )
    conn.execute(
        sa.text("UPDATE feed_sources SET filter_kw = :kw WHERE source_type = 'gig' AND is_builtin = 1")
        .bindparams(kw=json.dumps(_GIG_KW, ensure_ascii=False))
    )

    # 清理历史噪声：标题未命中关键词的 career/gig 条目
    if inspector.has_table("external_feed_items"):
        rows = conn.execute(
            sa.text("SELECT id, source_type, title FROM external_feed_items WHERE source_type IN ('career', 'gig')")
        ).fetchall()
        stale_ids = []
        for row in rows:
            title = row[2] or ""
            kws = _CAREER_KW if row[1] == "career" else _GIG_KW
            if not any(k in title for k in kws):
                stale_ids.append(row[0])
        for item_id in stale_ids:
            conn.execute(
                sa.text("DELETE FROM external_feed_items WHERE id = :id").bindparams(id=item_id)
            )


def downgrade() -> None:
    conn = op.get_bind()
    inspector = sa.inspect(conn)
    if inspector.has_table("feed_sources"):
        conn.execute(
            sa.text("UPDATE feed_sources SET filter_kw = NULL WHERE source_type IN ('career', 'gig') AND is_builtin = 1")
        )
