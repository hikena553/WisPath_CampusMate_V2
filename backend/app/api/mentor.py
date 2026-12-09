"""AI 成长导师场景配置：学生读取启用场景，管理员维护场景与提示词版本。"""
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user, require_role
from app.models.mentor import MentorPromptVersion, MentorScene
from app.models.user import User, UserRole

router = APIRouter(prefix="/api", tags=["AI 导师配置"])

DEFAULT_SCENES = [
    ("plan", "学习规划", "结合画像制定阶段计划", "规", "#4d6bfe", "#eef2ff",
     "结合我的成长画像、课程和学习情况，帮我制定一份可执行的学习规划，并拆成阶段任务。"),
    ("major", "专业学习", "课程重点与学习路径", "专", "#16a34a", "#ecfdf3",
     "结合我的专业和本学期课程，帮我梳理专业学习重点、推荐学习资源，并给出每周安排。"),
    ("career", "就业升学", "就业/考研方向与准备", "职", "#d97706", "#fffaeb",
     "结合我的成长档案和成绩，帮我分析适合的就业或考研方向，并给出从现在开始的准备路线。"),
    ("competition", "竞赛论文", "机会筛选与准备步骤", "赛", "#7c5cff", "#f3efff",
     "根据我的技能和项目经历，帮我筛选适合的竞赛或论文机会，并给出准备步骤。"),
]


def _ensure_defaults(db: Session) -> None:
    """空库时用应用连接写入默认场景，保证中文按 utf8mb4 落库。"""
    if db.query(MentorScene.id).first() is not None:
        return
    for i, (key, title, desc, glyph, color, tint, prompt) in enumerate(DEFAULT_SCENES):
        db.add(MentorScene(
            key=key, title=title, description=desc, glyph=glyph,
            color=color, tint=tint, prompt=prompt,
            enabled=True, sort_order=i, version=1,
        ))
    db.commit()


class SceneIn(BaseModel):
    key: str = Field(min_length=2, max_length=30)
    title: str = Field(min_length=1, max_length=50)
    description: str | None = Field(default=None, max_length=120)
    glyph: str = Field(default="导", max_length=4)
    color: str = Field(default="#4d6bfe", max_length=20)
    tint: str = Field(default="#eef2ff", max_length=20)
    prompt: str = Field(min_length=1)
    knowledge_categories: str | None = Field(default=None, max_length=300)
    enabled: bool = True
    sort_order: int = 0


def _out(s: MentorScene) -> dict:
    return {
        "id": s.id,
        "key": s.key,
        "title": s.title,
        "description": s.description,
        "glyph": s.glyph,
        "color": s.color,
        "tint": s.tint,
        "prompt": s.prompt,
        "knowledge_categories": s.knowledge_categories,
        "enabled": bool(s.enabled),
        "sort_order": s.sort_order,
        "version": s.version,
        "updated_at": s.updated_at.isoformat() if s.updated_at else None,
    }


@router.get("/mentor/scenes")
def list_enabled_scenes(
    db: Session = Depends(get_db),
    user: User = Depends(get_current_user),
):
    _ensure_defaults(db)
    rows = (
        db.query(MentorScene)
        .filter(MentorScene.enabled.is_(True))
        .order_by(MentorScene.sort_order, MentorScene.id)
        .all()
    )
    return [_out(r) for r in rows]


@router.get("/admin/mentor/scenes")
def admin_list_scenes(
    db: Session = Depends(get_db),
    user: User = Depends(require_role(UserRole.ADMIN)),
):
    _ensure_defaults(db)
    rows = db.query(MentorScene).order_by(MentorScene.sort_order, MentorScene.id).all()
    return [_out(r) for r in rows]


@router.post("/admin/mentor/scenes")
def admin_create_scene(
    payload: SceneIn,
    db: Session = Depends(get_db),
    user: User = Depends(require_role(UserRole.ADMIN)),
):
    if db.query(MentorScene.id).filter(MentorScene.key == payload.key).first():
        raise HTTPException(400, "场景 key 已存在")
    scene = MentorScene(**payload.model_dump())
    db.add(scene)
    db.flush()
    db.add(MentorPromptVersion(
        scene_id=scene.id, version=scene.version, prompt=scene.prompt, created_by=user.id
    ))
    db.commit()
    db.refresh(scene)
    return _out(scene)


@router.put("/admin/mentor/scenes/{scene_id}")
def admin_update_scene(
    scene_id: int,
    payload: SceneIn,
    db: Session = Depends(get_db),
    user: User = Depends(require_role(UserRole.ADMIN)),
):
    scene = db.get(MentorScene, scene_id)
    if not scene:
        raise HTTPException(404, "场景不存在")
    duplicate = db.query(MentorScene.id).filter(
        MentorScene.key == payload.key, MentorScene.id != scene_id
    ).first()
    if duplicate:
        raise HTTPException(400, "场景 key 已存在")
    prompt_changed = (payload.prompt or "").strip() != (scene.prompt or "").strip()
    for k, v in payload.model_dump().items():
        setattr(scene, k, v)
    if prompt_changed:
        scene.version = (scene.version or 1) + 1
        db.add(MentorPromptVersion(
            scene_id=scene.id, version=scene.version, prompt=scene.prompt, created_by=user.id
        ))
    db.commit()
    db.refresh(scene)
    return _out(scene)


@router.delete("/admin/mentor/scenes/{scene_id}")
def admin_delete_scene(
    scene_id: int,
    db: Session = Depends(get_db),
    user: User = Depends(require_role(UserRole.ADMIN)),
):
    scene = db.get(MentorScene, scene_id)
    if not scene:
        raise HTTPException(404, "场景不存在")
    db.query(MentorPromptVersion).filter(
        MentorPromptVersion.scene_id == scene_id
    ).delete(synchronize_session=False)
    db.delete(scene)
    db.commit()
    return {"message": "已删除"}


@router.get("/admin/mentor/scenes/{scene_id}/versions")
def admin_scene_versions(
    scene_id: int,
    db: Session = Depends(get_db),
    user: User = Depends(require_role(UserRole.ADMIN)),
):
    if not db.get(MentorScene, scene_id):
        raise HTTPException(404, "场景不存在")
    rows = (
        db.query(MentorPromptVersion)
        .filter(MentorPromptVersion.scene_id == scene_id)
        .order_by(MentorPromptVersion.version.desc())
        .all()
    )
    return [
        {
            "id": r.id,
            "version": r.version,
            "prompt": r.prompt,
            "created_by": r.created_by,
            "created_at": r.created_at.isoformat() if r.created_at else None,
        }
        for r in rows
    ]