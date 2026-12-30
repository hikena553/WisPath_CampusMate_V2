"""我的作品集 API：项目经历（复用成长档案 projects）+ 证书荣誉 + 个人简历。仅 HTTP 语义，业务下沉 services。"""
import base64
import json
from datetime import datetime, timezone
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel
from sqlalchemy import func
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user, require_role
from app.models.certificate import Certificate, CertStatus
from app.models.user import User, UserRole
from app.schemas.portfolio import (
    CertificateCreate, CertificateOut, AdminCertificateOut, ResumeCreate, ResumeGenerateIn,
    ResumeMatchIn, ResumeMatchOut, ResumeOut,
)
from app.services import portfolio_service, resume_export

router = APIRouter(prefix="/api/portfolio", tags=["我的作品集"])


# ==================== 证书荣誉 ====================

@router.get("/certificates", response_model=list[CertificateOut])
def list_certificates(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    return portfolio_service.list_certificates(db, current_user)


@router.post("/certificates", response_model=CertificateOut)
def create_certificate(
    req: CertificateCreate,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    return portfolio_service.create_certificate(db, current_user, req)


@router.put("/certificates/{cert_id}", response_model=CertificateOut)
def update_certificate(
    cert_id: int,
    req: CertificateCreate,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    return portfolio_service.update_certificate(db, current_user, cert_id, req)


@router.delete("/certificates/{cert_id}")
def delete_certificate(cert_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    return portfolio_service.delete_certificate(db, current_user, cert_id)


class CertificateReviewIn(BaseModel):
    action: str  # approve / reject
    note: str | None = None


AWARD_LEVEL_ZH = {
    "school": "校级", "city": "市级", "province": "省级",
    "national": "国家级", "international": "国际级",
}


def _parse_ai_review(raw: str | None) -> dict | None:
    if not raw:
        return None
    try:
        return json.loads(raw)
    except (ValueError, TypeError):
        return None


@router.get("/certificates/admin/list", response_model=list[AdminCertificateOut])
def list_certificates_for_admin(
    status: str | None = None,
    keyword: str | None = None,
    db: Session = Depends(get_db),
    _admin: User = Depends(require_role(UserRole.ADMIN)),
):
    """管理端证书审核列表：默认全部，可按 pending/approved/rejected 过滤。"""
    query = db.query(Certificate, User).join(User, User.id == Certificate.student_id)
    if status in ("pending", "approved", "rejected"):
        query = query.filter(Certificate.status == CertStatus(status))
    if keyword and keyword.strip():
        kw = f"%{keyword.strip()}%"
        query = query.filter(
            (Certificate.title.like(kw)) | (User.name.like(kw)) | (User.username.like(kw))
        )
    rows = query.order_by(Certificate.created_at.desc(), Certificate.id.desc()).limit(500).all()
    return [
        AdminCertificateOut(
            **CertificateOut.model_validate(cert).model_dump(),
            student_name=student.name,
            student_username=student.username,
            college=student.college,
            class_name=student.class_name,
            ai_review=_parse_ai_review(cert.ai_review),
        )
        for cert, student in rows
    ]


@router.get("/certificates/admin/stats")
def certificate_stats(
    db: Session = Depends(get_db),
    _admin: User = Depends(require_role(UserRole.ADMIN)),
):
    """证书审核统计分析：状态分布 / 奖项等级分布 / 近 12 个月提交趋势 / 审核时长。"""
    total = db.query(func.count(Certificate.id)).scalar() or 0
    by_status_rows = db.query(Certificate.status, func.count(Certificate.id)).group_by(Certificate.status).all()
    by_status = {row[0].value: int(row[1]) for row in by_status_rows}

    by_level_rows = (
        db.query(Certificate.award_level, func.count(Certificate.id))
        .filter(Certificate.award_level.isnot(None))
        .group_by(Certificate.award_level)
        .all()
    )
    by_level = [
        {"level": row[0].value, "label": AWARD_LEVEL_ZH.get(row[0].value, row[0].value), "count": int(row[1])}
        for row in by_level_rows
    ]

    # 近 12 个月提交趋势（按 created_at 分月；MySQL 用 date_format，SQLite 用 strftime）
    if db.bind is not None and db.bind.dialect.name == "mysql":
        month_expr = func.date_format(Certificate.created_at, "%Y-%m")
    else:
        month_expr = func.strftime("%Y-%m", Certificate.created_at)
    monthly_rows = (
        db.query(month_expr, func.count(Certificate.id))
        .filter(Certificate.created_at.isnot(None))
        .group_by(month_expr)
        .order_by(month_expr.desc())
        .limit(12)
        .all()
    )
    monthly = [{"month": row[0], "count": int(row[1])} for row in reversed(monthly_rows) if row[0]]

    return {
        "total": total,
        "pending": by_status.get("pending", 0),
        "approved": by_status.get("approved", 0),
        "rejected": by_status.get("rejected", 0),
        "ai_approved": int(
            db.query(func.count(Certificate.id))
            .filter(Certificate.status == CertStatus.APPROVED, Certificate.reviewed_by == "AI")
            .scalar() or 0
        ),
        "by_level": by_level,
        "monthly": monthly,
    }


CERT_AI_PROMPT = """你是高校奖状证书审核员，请直接对以下学生提交的证书做出审核结论，而不是给建议。

证书标题：{title}
竞赛/颁发名称：{competition}
学生自报等级：{award_level}
获奖日期：{date}
证书描述：{description}
是否附有奖状图片：{has_image}
学生：{student_name}（{student_username}，{college}）

判定标准：
- 信息自洽（标题/赛事/等级/日期相互匹配）、赛事真实可信、无造假迹象 → decision=approve，reason 给出通过理由（必填，说明为什么认可）；
- 信息缺失或矛盾、赛事不可考、有明显造假嫌疑 → decision=manual，转人工复核，risk_points 列出具体疑点。
宁缺毋滥：没有把握时一律转人工，不要猜测性通过。
严格输出 JSON（不要多余文字），结构：
{{"decision": "approve|manual", "reason": "审核理由（approve 必填，manual 时写转人工原因）", "risk_points": ["疑点1", ...], "suggest_level": "school|city|province|national|international|null"}}"""


@router.post("/certificates/{cert_id}/ai-review")
async def certificate_ai_review(
    cert_id: int,
    db: Session = Depends(get_db),
    admin: User = Depends(require_role(UserRole.ADMIN)),
):
    """AI 直接审核证书：判断可信的直接通过（理由由 AI 生成并通知学生），判断不行的转人工复核。"""
    cert = db.query(Certificate).filter(Certificate.id == cert_id).first()
    if not cert:
        raise HTTPException(404, "证书不存在")
    if cert.status != CertStatus.PENDING:
        raise HTTPException(400, "该证书已处理完毕，无需 AI 审核")

    from app.services.llm_service import _get_client, _get_llm_config

    config = _get_llm_config()
    if not config.get("api_key"):
        raise HTTPException(503, "未配置 LLM API Key，无法进行 AI 审核")

    student = db.query(User).filter(User.id == cert.student_id).first()
    prompt = CERT_AI_PROMPT.format(
        title=cert.title or "—",
        competition=cert.competition_name or "—",
        award_level=AWARD_LEVEL_ZH.get(cert.award_level.value, "未填写") if cert.award_level else "未填写",
        date=cert.date or "未填写",
        description=(cert.description or "—")[:500],
        has_image="是" if cert.image_url else "否",
        student_name=getattr(student, "name", "") or "未知",
        student_username=getattr(student, "username", "") or "未知",
        college=getattr(student, "college", "") or "未知",
    )

    import logging
    logger = logging.getLogger(__name__)
    try:
        resp = await _get_client().chat.completions.create(
            model=config.get("agent_model") or config["model"],
            messages=[{"role": "user", "content": prompt}],
            temperature=0.2,
            max_tokens=400,
        )
        text = (resp.choices[0].message.content or "").strip()
    except Exception as exc:
        logger.exception("证书 AI 审核调用失败 cert=%s", cert_id)
        raise HTTPException(502, f"AI 审核调用失败：{exc}") from exc

    # 容错解析：模型可能带 ```json 围栏
    if text.startswith("```"):
        text = text.strip("`").removeprefix("json").strip()
    try:
        result = json.loads(text)
    except ValueError as exc:
        raise HTTPException(502, "AI 返回内容无法解析，请重试") from exc

    reason = str(result.get("reason", "")).strip()[:300]
    risk_points = [str(p)[:120] for p in (result.get("risk_points") or [])][:6]
    auto_approved = result.get("decision") == "approve" and bool(reason)

    payload = {
        "decision": "approve" if auto_approved else "manual",
        "reason": reason,
        "risk_points": risk_points,
        "suggest_level": result.get("suggest_level") if result.get("suggest_level") in AWARD_LEVEL_ZH else None,
        "model": config.get("agent_model") or config["model"],
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "operator": admin.username,
        "auto_approved": auto_approved,
    }
    cert.ai_review = json.dumps(payload, ensure_ascii=False)

    if auto_approved:
        # AI 直接通过：通过理由必填（AI 生成），写入成长档案并通知学生
        cert.status = CertStatus.APPROVED
        cert.review_note = reason
        cert.reviewed_by = "AI"
        cert.reviewed_at = datetime.now(timezone.utc)
        from app.services.growth_sync import sync_certificate_approved
        sync_certificate_approved(db, cert)
        db.commit()
        db.refresh(cert)
        try:
            from app.services.notification_service import send_notification
            send_notification(
                db,
                user_id=cert.student_id,
                title="证书审核通过",
                content=f"「{cert.title}」已通过 AI 审核。审核意见：{reason}",
                link="/student/portfolio",
                related_id=cert.id,
                sender_id=admin.id,
            )
        except Exception:
            pass
    else:
        # 转人工：保持待审核，AI 疑点供管理员参考
        db.commit()
        db.refresh(cert)
    return payload


@router.post("/certificates/{cert_id}/review", response_model=CertificateOut)
def review_certificate(
    cert_id: int,
    body: CertificateReviewIn,
    db: Session = Depends(get_db),
    admin: User = Depends(require_role(UserRole.ADMIN)),
):
    """管理员审核学生证书：approve 通过（理由必填），reject 驳回。"""
    cert = db.query(Certificate).filter(Certificate.id == cert_id).first()
    if not cert:
        raise HTTPException(404, "证书不存在")
    if body.action not in ("approve", "reject"):
        raise HTTPException(400, "action 必须为 approve 或 reject")
    approved = body.action == "approve"
    note = (body.note or "").strip()
    if approved and not note:
        raise HTTPException(400, "通过审核必须填写审核理由")
    cert.status = CertStatus.APPROVED if approved else CertStatus.REJECTED
    cert.review_note = note or None
    cert.reviewed_by = admin.username
    cert.reviewed_at = datetime.now(timezone.utc)
    # 审核通过自动写入学生成长档案（honor 记录，附带奖状图片），旁路失败不影响审核
    if approved:
        from app.services.growth_sync import sync_certificate_approved
        sync_certificate_approved(db, cert)
    db.commit()
    db.refresh(cert)

    # 审核结果回推学生：消息中心可见，点进去是作品集
    try:
        from app.services.notification_service import send_notification
        send_notification(
            db,
            user_id=cert.student_id,
            title="证书审核通过" if approved else "证书被驳回",
            content=(
                f"「{cert.title}」已通过审核。" + (f"审核意见：{note}" if note else "")
                if approved
                else f"「{cert.title}」未通过审核。" + (f"原因：{note}" if note else "")
            ),
            link="/student/portfolio",
            related_id=cert.id,
            sender_id=admin.id,
        )
    except Exception:
        # 通知失败不影响审核结果
        pass
    return cert


# ==================== 个人简历 ====================

@router.get("/resumes", response_model=list[ResumeOut])
def list_resumes(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    return portfolio_service.list_resumes(db, current_user)


@router.post("/resumes", response_model=ResumeOut)
def create_resume(
    req: ResumeCreate,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    return portfolio_service.create_resume(db, current_user, req)


@router.put("/resumes/{resume_id}/current", response_model=ResumeOut)
def set_current_resume(resume_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    return portfolio_service.set_current_resume(db, current_user, resume_id)


@router.delete("/resumes/{resume_id}")
def delete_resume(resume_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    return portfolio_service.delete_resume(db, current_user, resume_id)

# ==================== 简历导出 ====================

def _resolve_photo_bytes(url: str | None) -> bytes | None:
    """把上传文件 URL 解析成字节（证件照渲染用）。

    上传接口落盘在 backend/uploads/ 下的子目录里，URL 形态可能是
    /uploads/x.jpg、/api/files/x.jpg 或带域名的绝对地址——统一按文件名
    在 uploads 下找，找不到就返回 None（照片缺席不该挡住导出）。
    """
    if not url:
        return None
    name = Path(url).name.strip()
    if not name:
        return None
    root = Path(__file__).resolve().parents[2] / "uploads"
    if root.exists():
        for p in root.rglob(name):
            try:
                return p.read_bytes()
            except OSError:
                continue
    return None


@router.get("/resume/options")
def resume_options():
    """导出向导第 1 步要用的选项：行业 → 岗位两级，加求职类型与模板。"""
    return {
        "industries": [
            {"key": k, "label": v["label"],
             "jobs": [{"key": j["key"], "label": j["label"]} for j in v["jobs"]]}
            for k, v in resume_export.INDUSTRIES.items()
        ],
        "job_types": resume_export.JOB_TYPE_OPTIONS,
        "templates": resume_export.TEMPLATES,
    }


@router.get("/resume/template-preview")
def resume_template_preview(
    template_key: str = "classic",
    photo_url: str | None = None,
    industry: str | None = None,
    job_key: str | None = None,
    custom_job: str | None = None,
    job_type: str = "",
    city: str = "",
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """模板预览 = 真实渲染。

    用学生自己的档案按该模板走与导出完全相同的渲染管线（render_pdf +
    build_header/build_sections）出一页 PDF，再用 pymupdf 转 PNG 回给前端。
    这样第 3 步看到的缩略图就是导出效果本身——模板样式不会再和 docx/pdf
    对不上，上传的证件照也会如实出现在预览里。
    """
    import fitz  # pymupdf

    template = resume_export.TEMPLATE_MAP.get(template_key)
    if not template:
        raise HTTPException(404, "模板不存在")
    profile = resume_export.collect_profile(db, current_user)
    target = resume_export.find_job(industry, job_key, custom_job)
    match = resume_export.evaluate(profile, industry, job_key, custom_job)
    header = resume_export.build_header(
        profile, target,
        {"match_score": match["score"], "job_type": job_type, "city": city},
    )
    sections = resume_export.build_sections(profile, target, match, template)
    try:
        pdf_bytes = resume_export.render_pdf(
            header, sections, template, photo=_resolve_photo_bytes(photo_url),
        )
    except RuntimeError as exc:
        raise HTTPException(503, str(exc)) from exc
    doc = fitz.open(stream=pdf_bytes, filetype="pdf")
    pix = doc[0].get_pixmap(matrix=fitz.Matrix(1.6, 1.6))
    png = pix.tobytes("png")
    return {
        "template_key": template_key,
        "image": "data:image/png;base64," + base64.b64encode(png).decode("ascii"),
    }


@router.post("/resume/match", response_model=ResumeMatchOut)
def resume_match(
    req: ResumeMatchIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """只算匹配度，不生成文件——向导第 2 步用它实时反馈，改岗位就重算。"""
    profile = resume_export.collect_profile(db, current_user)
    return resume_export.evaluate(profile, req.industry, req.job_key, req.custom_job)


@router.post("/resume/generate")
def resume_generate(
    req: ResumeGenerateIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """生成简历并直接回文件（base64）。

    不回 URL 是因为下载链接要带鉴权头，``window.open`` 发不出 Bearer；
    走 base64 让前端自己拼 Blob，手机端「保存到本地」也更稳。
    """
    if req.fmt not in ("docx", "pdf"):
        raise HTTPException(400, "只支持 docx / pdf")
    try:
        result = resume_export.generate(
            db, current_user,
            job_key=req.job_key, industry=req.industry, custom_job=req.custom_job,
            job_type=req.job_type,
            city=req.city, template_key=req.template_key, fmt=req.fmt,
            objective=req.objective,
            photo=_resolve_photo_bytes(req.photo_url),
        )
    except RuntimeError as exc:
        # 缺中文字体等环境问题：给出可执行的提示，而不是 500 空白
        raise HTTPException(503, str(exc)) from exc

    data: bytes = result["data"]
    resume_id = None
    if req.save:
        docs = Path(__file__).resolve().parents[2] / "uploads" / "documents"
        docs.mkdir(parents=True, exist_ok=True)
        stored = f"resume_{current_user.id}_{datetime.now():%Y%m%d%H%M%S}.{result['format']}"
        (docs / stored).write_bytes(data)
        row = portfolio_service.create_resume(
            db, current_user,
            ResumeCreate(filename=result["filename"],
                         url=f"/api/files/documents/{stored}",
                         file_size=len(data)),
        )
        resume_id = row.id

    return {
        "filename": result["filename"],
        "mime": result["mime"],
        "size": len(data),
        "format": result["format"],
        "match": result["match"],
        "sections": result["sections"],
        "resume_id": resume_id,
        "b64": base64.b64encode(data).decode("ascii"),
    }
