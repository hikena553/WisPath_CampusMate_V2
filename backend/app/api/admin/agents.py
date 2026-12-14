"""管理端 AI 服务：Agent 配置、提示词版本回滚、调用记录。"""
import json
import re
from datetime import datetime, timedelta

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy import func
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import require_role
from app.models.agent import AgentDefinition, AgentPromptVersion, AgentRun
from app.models.user import User, UserRole
from app.services import agent_registry

router = APIRouter(tags=["admin-agents"])
_admin = require_role(UserRole.ADMIN)
_BUILTIN_CODES = {item["code"] for item in agent_registry.DEFAULT_AGENTS}


def _out(a: AgentDefinition) -> dict:
    return {
        "id": a.id,
        "code": a.code,
        "name": a.name,
        "description": a.description,
        "system_prompt": a.system_prompt,
        "tools_json": a.tools_json,
        "knowledge_categories": a.knowledge_categories,
        "trigger_keywords": a.trigger_keywords,
        "model": a.model,
        "temperature": a.temperature,
        "max_tokens": a.max_tokens,
        "is_router": a.is_router,
        "is_builtin": a.code in _BUILTIN_CODES,
        "enabled": a.enabled,
        "sort_order": a.sort_order,
    }


class AgentUpdateIn(BaseModel):
    name: str | None = None
    description: str | None = None
    system_prompt: str | None = None
    tools_json: str | None = None
    knowledge_categories: str | None = None
    trigger_keywords: str | None = None
    model: str | None = None
    temperature: float | None = None
    max_tokens: int | None = None
    enabled: bool | None = None
    sort_order: int | None = None


class AgentCreateIn(BaseModel):
    code: str
    name: str
    description: str | None = None
    system_prompt: str
    tools_json: str | None = None
    knowledge_categories: str | None = None
    trigger_keywords: str | None = None
    model: str | None = None
    temperature: float = Field(0.5, ge=0, le=2)
    max_tokens: int = Field(2600, ge=256, le=16000)
    enabled: bool = True
    sort_order: int | None = None


def _run_out(r: AgentRun, names: dict[int, str]) -> dict:
    return {
        "id": r.id,
        "agent_code": r.agent_code,
        "user_id": r.user_id,
        "user_name": names.get(r.user_id, ""),
        "conversation_id": r.conversation_id,
        "input_text": r.input_text,
        "output_text": r.output_text,
        "success": r.success,
        "duration_ms": r.duration_ms,
        "created_at": r.created_at.isoformat() if r.created_at else None,
    }


@router.get("/agents")
def list_agents(admin: User = Depends(_admin), db: Session = Depends(get_db)):
    return [_out(a) for a in agent_registry.list_agents(db)]


@router.post("/agents", status_code=201)
def create_agent(
    body: AgentCreateIn,
    admin: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    code = (body.code or "").strip().lower()
    if not re.fullmatch(r"[a-z][a-z0-9_]{1,29}", code):
        raise HTTPException(400, "Agent Key 需以小写字母开头，仅含小写字母、数字和下划线，长度 2-30")

    name = (body.name or "").strip()
    prompt = (body.system_prompt or "").strip()
    if not name or not prompt:
        raise HTTPException(400, "名称和系统提示词不能为空")
    if db.query(AgentDefinition.id).filter(AgentDefinition.code == code).first():
        raise HTTPException(409, "Agent Key 已存在")

    tools_json = None
    if body.tools_json and body.tools_json.strip():
        try:
            tools = json.loads(body.tools_json)
        except json.JSONDecodeError:
            raise HTTPException(400, "可用工具必须是 JSON 数组")
        if not isinstance(tools, list) or not all(isinstance(x, str) for x in tools):
            raise HTTPException(400, "可用工具必须是字符串 JSON 数组")
        tools_json = json.dumps(tools, ensure_ascii=False)

    sort_order = body.sort_order
    if sort_order is None:
        sort_order = int((db.query(func.max(AgentDefinition.sort_order)).scalar() or 0) + 1)

    agent = AgentDefinition(
        code=code,
        name=name,
        description=(body.description or "").strip() or None,
        system_prompt="",
        tools_json=tools_json,
        knowledge_categories=(body.knowledge_categories or "").strip() or None,
        trigger_keywords=(body.trigger_keywords or "").strip() or None,
        model=(body.model or "").strip() or None,
        temperature=body.temperature,
        max_tokens=body.max_tokens,
        is_router=False,
        enabled=body.enabled,
        sort_order=max(0, sort_order),
    )
    db.add(agent)
    db.flush()
    agent_registry.save_prompt(db, agent, prompt, created_by=admin.id)
    db.refresh(agent)
    return _out(agent)


@router.delete("/agents/{code}")
def delete_agent(
    code: str,
    admin: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    if code in _BUILTIN_CODES:
        raise HTTPException(400, "内置 Agent 不可删除")
    agent = db.query(AgentDefinition).filter(AgentDefinition.code == code).first()
    if not agent:
        raise HTTPException(404, "Agent 不存在")
    if agent.is_router:
        raise HTTPException(400, "主控 Agent 不可删除")
    db.query(AgentPromptVersion).filter(
        AgentPromptVersion.agent_code == code
    ).delete(synchronize_session=False)
    db.delete(agent)
    db.commit()
    return {"ok": True}


@router.put("/agents/{code}")
def update_agent(
    code: str,
    body: AgentUpdateIn,
    admin: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    agent = agent_registry.get_agent(db, code)
    if not agent:
        raise HTTPException(404, "Agent 不存在")
    data = body.model_dump(exclude_unset=True)
    prompt = data.pop("system_prompt", None)
    if prompt is not None:
        agent_registry.save_prompt(db, agent, prompt, created_by=admin.id)
    for k, v in data.items():
        if v is not None:
            setattr(agent, k, v)
    db.commit()
    db.refresh(agent)
    return _out(agent)


@router.get("/agents/{code}/versions")
def list_versions(code: str, admin: User = Depends(_admin), db: Session = Depends(get_db)):
    rows = (
        db.query(AgentPromptVersion)
        .filter(AgentPromptVersion.agent_code == code)
        .order_by(AgentPromptVersion.version.desc())
        .limit(30)
        .all()
    )
    return [
        {
            "id": r.id,
            "version": r.version,
            "system_prompt": r.system_prompt,
            "created_at": r.created_at.isoformat() if r.created_at else None,
        }
        for r in rows
    ]


@router.post("/agents/{code}/rollback/{version}")
def rollback(code: str, version: int, admin: User = Depends(_admin), db: Session = Depends(get_db)):
    agent = agent_registry.get_agent(db, code)
    if not agent:
        raise HTTPException(404, "Agent 不存在")
    row = (
        db.query(AgentPromptVersion)
        .filter(AgentPromptVersion.agent_code == code, AgentPromptVersion.version == version)
        .first()
    )
    if not row:
        raise HTTPException(404, "版本不存在")
    agent_registry.save_prompt(db, agent, row.system_prompt, created_by=admin.id)
    db.refresh(agent)
    return _out(agent)


@router.get("/agent-runs/page")
def list_runs_page(
    agent_code: str | None = Query(None),
    days: int = Query(7, ge=1, le=90),
    page: int = Query(1, ge=1),
    page_size: int = Query(10, ge=1, le=100),
    admin: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    since = datetime.utcnow() - timedelta(days=days)
    query = db.query(AgentRun).filter(AgentRun.created_at >= since)
    if agent_code:
        query = query.filter(AgentRun.agent_code == agent_code)
    total = query.count()
    rows = (
        query.order_by(AgentRun.created_at.desc())
        .offset((page - 1) * page_size)
        .limit(page_size)
        .all()
    )
    user_ids = {r.user_id for r in rows}
    names = {
        uid: name for uid, name in db.query(User.id, User.name).filter(User.id.in_(user_ids)).all()
    } if user_ids else {}
    return {
        "items": [_run_out(r, names) for r in rows],
        "total": total,
        "page": page,
        "page_size": page_size,
    }


@router.get("/agent-runs")
def list_runs(
    agent_code: str | None = Query(None),
    days: int = Query(7, ge=1, le=90),
    limit: int = Query(100, ge=1, le=500),
    admin: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    since = datetime.utcnow() - timedelta(days=days)
    query = db.query(AgentRun).filter(AgentRun.created_at >= since)
    if agent_code:
        query = query.filter(AgentRun.agent_code == agent_code)
    rows = query.order_by(AgentRun.created_at.desc()).limit(limit).all()
    user_ids = {r.user_id for r in rows}
    names = {
        uid: name for uid, name in db.query(User.id, User.name).filter(User.id.in_(user_ids)).all()
    } if user_ids else {}
    return [_run_out(r, names) for r in rows]