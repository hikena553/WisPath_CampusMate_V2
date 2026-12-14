"""把管理员画布上的资讯账号单向映射成社区圈子。

规则（与产品确认过的「账号单向生成圈子」一致）：
- 每个启用且已接入资讯站的 MediaAccount 对应一个 CommunityCircle，
  owner_id 复用账号的 user_id，因此天然「一账号一圈」，无需额外映射表；
- 圈子名取账号昵称去掉「绵小城」前缀（AI前沿 / 时政小助手 …），
  分类按 content_scope 映射；
- 学生自建圈子不经过这里，也不会反向影响管理员画布。
"""
from __future__ import annotations

from sqlalchemy.orm import Session

from app.models.community import CommunityCircle
from app.models.media import MediaAccount
from app.models.user import User

# content_scope → (圈子分类, 简介里的频道名)
SCOPE_LABEL: dict[str, tuple[str, str]] = {
    "news": ("时政", "时政资讯"),
    "ai_news": ("AI", "AI 前沿"),
    "papers": ("论文", "论文速递"),
    "opensource": ("开源", "开源项目"),
    "agents": ("智能体", "智能体观察"),
    "rankings": ("榜单", "权威榜单"),
    "cn_ai": ("国产模型", "国产模型"),
}


def _short_name(name: str) -> str:
    return name[3:] if name.startswith("绵小城") else name


def ensure_media_circles(db: Session, commit: bool = True) -> dict[int, int]:
    """幂等生成资讯账号对应的圈子，返回 user_id → circle_id。"""
    accounts = db.query(MediaAccount).filter(
        MediaAccount.is_enabled.is_(True),
        MediaAccount.station_connected.is_(True),
    ).all()
    if not accounts:
        return {}

    users = {
        u.id: u
        for u in db.query(User).filter(User.id.in_([a.user_id for a in accounts])).all()
    }
    result: dict[int, int] = {}

    for acc in accounts:
        user = users.get(acc.user_id)
        if not user:
            continue
        scope = ""
        if isinstance(acc.content_scope, list) and acc.content_scope:
            scope = str(acc.content_scope[0])
        category, desc = SCOPE_LABEL.get(scope, ("资讯", "校园资讯"))
        name = _short_name(user.name or f"资讯{acc.id}")

        circle = (
            db.query(CommunityCircle)
            .filter(CommunityCircle.owner_id == acc.user_id)
            .first()
        )
        if circle:
            # 账号改名 / 改方向后同步圈子；名称被其他圈子占用时保留原名
            if circle.name != name and not db.query(CommunityCircle.id).filter(
                CommunityCircle.name == name, CommunityCircle.id != circle.id
            ).first():
                circle.name = name
            circle.category = category
            circle.description = f"绵小城资讯账号 · {desc}"
        else:
            if db.query(CommunityCircle.id).filter(CommunityCircle.name == name).first():
                name = f"{name}·资讯"
            circle = CommunityCircle(
                name=name,
                description=f"绵小城资讯账号 · {desc}",
                category=category,
                owner_id=acc.user_id,
            )
            db.add(circle)
            db.flush()
        result[acc.user_id] = circle.id

    if commit:
        db.commit()
    return result