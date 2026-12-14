"""匿名问卷互评接口：问卷管理 + 匿名提交 + 聚合结果（不回传任何单条答卷）。"""
import logging

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user, require_role
from app.models.peer_survey import PeerSurveyResponse, PeerSurveyStatus
from app.models.user import User, UserRole
from app.schemas.peer_survey import (
    PeerSurveyAIDraftIn,
    PeerSurveyAIDraftOut,
    PeerSurveyCreate,
    PeerSurveyMineItem,
    PeerSurveyOut,
    PeerSurveyResult,
    PeerSurveyStatusUpdate,
    PeerSurveySubmit,
    PeerSurveyUpdate,
)
from app.services import peer_survey_analysis, peer_survey_service, teacher_ai_draft_service

logger = logging.getLogger(__name__)

router = APIRouter(prefix="/api/peer-surveys", tags=["peer-surveys"])

_teacher_only = require_role(UserRole.ADMIN)


@router.get("/mine", response_model=list[PeerSurveyMineItem])
def my_results(user: User = Depends(_teacher_only), db: Session = Depends(get_db)):
    """我的被评结果（仅聚合，匿名）。"""
    return peer_survey_service.my_results(db, user.id)


@router.get("", response_model=list[PeerSurveyOut])
def list_surveys(
    limit: int = Query(default=100, ge=1, le=300),
    offset: int = Query(default=0, ge=0),
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    items, _ = peer_survey_service.list_surveys(
        db, user=user, limit=limit, offset=offset
    )
    # 标注当前用户是否已提交（对每个开放问卷）
    token_cache: dict[int, str] = {}
    enriched = []
    for it in items:
        token = token_cache.setdefault(it["id"], peer_survey_service.compute_token(user.id, it["id"]))
        submitted = peer_survey_service.has_submitted(db, it["id"], token)
        enriched.append({**it, "my_submitted": submitted})
    return enriched


@router.get("/overview")
def survey_overview(
    user: User = Depends(_teacher_only),
    db: Session = Depends(get_db),
):
    """管理员问卷总览：参与率、覆盖学生、趋势与对象统计。"""
    return peer_survey_service.overview(db)


class StudentSurveyDraftIn(BaseModel):
    brief: str = Field(default="", max_length=500)
    points: list[str] = Field(default_factory=list, max_length=10)
    reference: str = Field(default="", max_length=1200)
    max_length: int = Field(default=500, ge=20, le=2000)


class StudentSurveyDraftOut(BaseModel):
    text: str
    source: str = "ai"


@router.post("/ai-suggestion", response_model=StudentSurveyDraftOut)
async def student_ai_suggestion(
    payload: StudentSurveyDraftIn,
    user: User = Depends(get_current_user),
):
    """学生填写匿名问卷时的 AI 建议：学生可用，失败回退本地草稿。"""
    if user.role != UserRole.STUDENT:
        raise HTTPException(403)
    try:
        text = await teacher_ai_draft_service.ai_draft(
            scene="给同学的匿名评价建议",
            brief=payload.brief,
            points=payload.points,
            reference=payload.reference,
            max_length=payload.max_length,
            persona="正在填写匿名问卷的在校学生",
        )
        return StudentSurveyDraftOut(text=text, source="ai")
    except Exception:
        logger.warning("学生问卷 AI 建议失败，使用本地兜底", exc_info=True)
        fallback = teacher_ai_draft_service.fallback_text(
            brief=payload.brief,
            points=payload.points,
            reference=payload.reference,
            max_length=payload.max_length,
        )
        return StudentSurveyDraftOut(text=fallback, source="rule")


@router.post("/ai-draft", response_model=PeerSurveyAIDraftOut)
async def ai_draft(
    payload: PeerSurveyAIDraftIn,
    user: User = Depends(_teacher_only),
):
    """AI 辅助发起：一句场景描述 → 推荐标题与评价维度（模型不可用时本地兜底）。"""
    return await peer_survey_service.ai_draft(payload.scene, payload.target_type)


@router.post("", response_model=PeerSurveyOut)
def create_survey(
    payload: PeerSurveyCreate,
    user: User = Depends(_teacher_only),
    db: Session = Depends(get_db),
):
    try:
        survey = peer_survey_service.create_survey(
            db,
            created_by=user.id,
            title=payload.title,
            target_type=payload.target_type,
            target_scope=payload.target_scope,
            target_id=payload.target_id,
            period=payload.period,
            scale_hint=payload.scale_hint,
            questions=[q.model_dump() for q in payload.questions],
            status=payload.status,
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    return peer_survey_service.serialize(survey)


@router.put("/{survey_id}", response_model=PeerSurveyOut)
def update_survey(
    survey_id: int,
    payload: PeerSurveyUpdate,
    user: User = Depends(_teacher_only),
    db: Session = Depends(get_db),
):
    survey = peer_survey_service.get_survey(db, survey_id)
    if not survey:
        raise HTTPException(status_code=404, detail="问卷不存在")
    try:
        peer_survey_service.update_survey(
            db,
            survey,
            title=payload.title,
            target_scope=payload.target_scope,
            target_id=payload.target_id,
            period=payload.period,
            scale_hint=payload.scale_hint,
            questions=(
                [q.model_dump() for q in payload.questions]
                if payload.questions is not None
                else None
            ),
        )
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    count = (
        db.query(PeerSurveyResponse)
        .filter(PeerSurveyResponse.survey_id == survey.id)
        .count()
    )
    return peer_survey_service.serialize(survey, count)


@router.delete("/{survey_id}")
def delete_survey(
    survey_id: int,
    user: User = Depends(_teacher_only),
    db: Session = Depends(get_db),
):
    survey = peer_survey_service.get_survey(db, survey_id)
    if not survey:
        raise HTTPException(status_code=404, detail="问卷不存在")
    deleted = peer_survey_service.delete_survey(db, survey)
    return {"message": "问卷已删除", "deleted_responses": deleted}


@router.post("/{survey_id}/duplicate", response_model=PeerSurveyOut)
def duplicate_survey(
    survey_id: int,
    user: User = Depends(_teacher_only),
    db: Session = Depends(get_db),
):
    survey = peer_survey_service.get_survey(db, survey_id)
    if not survey:
        raise HTTPException(status_code=404, detail="问卷不存在")
    copy = peer_survey_service.duplicate_survey(db, survey, created_by=user.id)
    return peer_survey_service.serialize(copy)


@router.patch("/{survey_id}/status", response_model=PeerSurveyOut)
def update_status(
    survey_id: int,
    payload: PeerSurveyStatusUpdate,
    user: User = Depends(_teacher_only),
    db: Session = Depends(get_db),
):
    survey = peer_survey_service.get_survey(db, survey_id)
    if not survey:
        raise HTTPException(status_code=404, detail="问卷不存在")
    if user.role != UserRole.ADMIN and survey.created_by != user.id:
        raise HTTPException(status_code=403, detail="只能操作本人创建的问卷")
    peer_survey_service.update_status(db, survey, payload.status)
    count = (
        db.query(PeerSurveyResponse)
        .filter(PeerSurveyResponse.survey_id == survey.id)
        .count()
    )
    return peer_survey_service.serialize(survey, count)


@router.post("/{survey_id}/responses")
def submit_response(
    survey_id: int,
    payload: PeerSurveySubmit,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """匿名提交：不记录提交人，仅落 HMAC 令牌用于防重。"""
    survey = peer_survey_service.get_survey(db, survey_id)
    if not survey:
        raise HTTPException(status_code=404, detail="问卷不存在")
    if survey.status != PeerSurveyStatus.OPEN:
        raise HTTPException(status_code=400, detail="问卷未开放，无法提交")
    if not peer_survey_service.is_eligible(db, survey, user):
        raise HTTPException(status_code=403, detail="你不在该问卷的评价范围内")

    if survey.target_scope:
        target_id = survey.target_id or 0
    else:
        target_id = payload.target_teacher_id or 0
        if not target_id:
            raise HTTPException(status_code=400, detail="请选择评价对象")

    token = peer_survey_service.compute_token(user.id, survey.id)
    try:
        peer_survey_service.submit_response(
            db,
            survey=survey,
            target_id=target_id,
            scores=payload.scores,
            suggestion=payload.suggestion,
            token=token,
        )
    except ValueError as exc:
        raise HTTPException(status_code=409, detail=str(exc))
    # 提交结果不回传任何可回溯信息
    return {"message": "提交成功（匿名）"}


@router.get("/{survey_id}/result", response_model=PeerSurveyResult)
def survey_result(
    survey_id: int,
    target_teacher_id: int | None = Query(default=None),
    user: User = Depends(_teacher_only),
    db: Session = Depends(get_db),
):
    survey = peer_survey_service.get_survey(db, survey_id)
    if not survey:
        raise HTTPException(status_code=404, detail="问卷不存在")
    if user.role != UserRole.ADMIN and survey.created_by != user.id:
        raise HTTPException(status_code=403, detail="只能查看本人创建的问卷结果")
    return peer_survey_service.aggregate(db, survey, target_teacher_id=target_teacher_id)


@router.get("/{survey_id}/analysis")
async def survey_analysis(
    survey_id: int,
    user: User = Depends(_teacher_only),
    db: Session = Depends(get_db),
):
    """单份问卷的智能分析：优先大模型，失败时回退本地规则。"""
    survey = peer_survey_service.get_survey(db, survey_id)
    if not survey:
        raise HTTPException(status_code=404, detail="问卷不存在")
    if user.role != UserRole.ADMIN and survey.created_by != user.id:
        raise HTTPException(status_code=403, detail="只能分析本人创建的问卷")
    return await peer_survey_analysis.analyze(db, survey)