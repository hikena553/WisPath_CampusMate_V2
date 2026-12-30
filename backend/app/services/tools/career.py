"""学生端就业投递工具 handlers：就业平台、招考/兼职公告、我的投递与状态更新，
以及阶段五补齐的简历生成 / 导出 / 岗位匹配（复用 resume_export 渲染管线）与兼职信息查询。

对应 Java `module/career` 的 /api/career/* 接口；Python 侧直接读写同一组表，
保证智能体（专业发展 Agent）与学生端「求职中心」数据完全同源。
"""

from datetime import datetime, timezone
from pathlib import Path

from sqlalchemy.orm import Session

from app.models.career import JobApplication, JobPlatform
from app.models.feed import ExternalFeedItem
from app.models.user import User
from app.schemas.portfolio import ResumeCreate
from app.services import portfolio_service, resume_export

_UPLOAD_DOCUMENTS = Path(__file__).resolve().parents[3] / "uploads" / "documents"

APPLICATION_STATUSES = ("todo", "applied", "viewed", "interview", "offer", "rejected", "archived")
STATUS_LABELS = {
    "todo": "待投递",
    "applied": "已投递",
    "viewed": "已查看",
    "interview": "面试中",
    "offer": "已录用",
    "rejected": "未通过",
    "archived": "已归档",
}
CATEGORY_LABELS = {
    "comprehensive": "综合招聘",
    "soe": "央国企",
    "campus": "就业服务",
    "gig": "兼职外包",
}


def _fmt_time(value) -> str | None:
    if value is None:
        return None
    if isinstance(value, datetime):
        return value.strftime("%Y-%m-%d %H:%M")
    return str(value)[:16]


def _platform_dict(p: JobPlatform) -> dict:
    return {
        "id": p.id,
        "code": p.code,
        "name": p.name,
        "category": p.category,
        "category_label": CATEGORY_LABELS.get(p.category, p.category),
        "entry_url": p.entry_url,
        "search_url_template": p.search_url_template,
        "remark": p.remark,
    }


def _application_dict(a: JobApplication) -> dict:
    return {
        "id": a.id,
        "platform_name": a.platform_name,
        "job_title": a.job_title,
        "company": a.company,
        "city": a.city,
        "status": a.status,
        "status_label": STATUS_LABELS.get(a.status, a.status),
        "resume_filename": a.resume_filename,
        "note": a.note,
        "applied_at": _fmt_time(a.applied_at),
        "created_at": _fmt_time(a.created_at),
    }


def _query_job_platforms(db: Session, args: dict, user: User) -> dict:
    category = (args.get("category") or "").strip()
    query = db.query(JobPlatform).filter(JobPlatform.enabled.is_(True))
    if category and category != "all":
        query = query.filter(JobPlatform.category == category)
    rows = query.order_by(JobPlatform.sort_order.asc(), JobPlatform.id.asc()).limit(20).all()
    platforms = [_platform_dict(p) for p in rows]
    return {
        "success": True,
        "total": len(platforms),
        "platforms": platforms,
        "message": (
            f"共找到 {len(platforms)} 个可用就业平台，学生可在「求职中心 → 就业平台」进入官网投递，"
            "或说“帮我记录一条投递”创建投递任务。"
            if platforms else "当前没有启用中的就业平台，请管理员在后台「就业平台管控」中配置。"
        ),
    }


def _recommend_job_notices(db: Session, args: dict, user: User) -> dict:
    notice_type = (args.get("notice_type") or "all").strip()
    keyword = (args.get("keyword") or args.get("q") or "").strip()
    limit = int(args.get("limit") or 10)
    limit = max(1, min(limit, 20))

    query = db.query(ExternalFeedItem).filter(ExternalFeedItem.review_status == "approved")
    if notice_type in ("career", "gig"):
        query = query.filter(ExternalFeedItem.source_type == notice_type)
    else:
        query = query.filter(ExternalFeedItem.source_type.in_(("career", "gig")))
    if keyword:
        like = f"%{keyword}%"
        query = query.filter(
            (ExternalFeedItem.title.like(like)) | (ExternalFeedItem.summary.like(like))
        )
    rows = query.order_by(
        ExternalFeedItem.is_highlight.desc(),
        ExternalFeedItem.published_at.desc(),
        ExternalFeedItem.id.desc(),
    ).limit(limit).all()
    notices = [
        {
            "id": n.id,
            "source_type": n.source_type,
            "title": n.title,
            "summary": (n.summary or "")[:120],
            "link": n.link,
            "source_name": n.source_name,
            "is_highlight": bool(n.is_highlight),
            "published_at": _fmt_time(n.published_at),
        }
        for n in rows
    ]
    return {
        "success": True,
        "total": len(notices),
        "notices": notices,
        "message": (
            f"共找到 {len(notices)} 条{'兼职/外包' if notice_type == 'gig' else '招考'}信息。"
            if notices else "暂未找到匹配的招考公告或兼职信息，可稍后再看或换关键词搜索。"
        ),
    }


def _query_my_applications(db: Session, args: dict, user: User) -> dict:
    status = (args.get("status") or "").strip()
    query = db.query(JobApplication).filter(JobApplication.user_id == user.id)
    if status and status in APPLICATION_STATUSES:
        query = query.filter(JobApplication.status == status)
    rows = query.order_by(JobApplication.created_at.desc(), JobApplication.id.desc()).limit(20).all()
    applications = [_application_dict(a) for a in rows]

    # 统计口径与 Java CareerService 保持一致
    all_rows = db.query(JobApplication).filter(JobApplication.user_id == user.id).all()
    by_status = {s: 0 for s in APPLICATION_STATUSES}
    for a in all_rows:
        by_status[a.status] = by_status.get(a.status, 0) + 1
    total = len(all_rows)
    submitted = sum(by_status[s] for s in ("applied", "viewed", "interview", "offer", "rejected"))
    replied = sum(by_status[s] for s in ("viewed", "interview", "offer", "rejected"))
    reply_rate = round(replied * 100.0 / submitted, 1) if submitted else 0.0
    return {
        "success": True,
        "total": total,
        "submitted": submitted,
        "reply_rate": reply_rate,
        "by_status": by_status,
        "applications": applications,
        "message": (
            f"你共有 {total} 条投递记录，已投递 {submitted} 条，回复率 {reply_rate}%。"
            if total else "你还没有投递记录，可以说“我想投递某平台某岗位”，我帮你创建投递任务。"
        ),
    }


def _create_job_application(db: Session, args: dict, user: User) -> dict:
    job_title = (args.get("job_title") or "").strip()
    if not job_title:
        return {"success": False, "message": "请告诉我岗位名称，例如“Java 后端开发工程师”。"}

    platform = None
    platform_id = args.get("platform_id")
    if platform_id:
        try:
            platform = db.query(JobPlatform).filter(JobPlatform.id == int(platform_id)).first()
        except (TypeError, ValueError):
            platform = None
    if platform is None:
        pname = (args.get("platform_name") or "").strip()
        if pname:
            platform = (
                db.query(JobPlatform)
                .filter(JobPlatform.name.like(f"%{pname}%"), JobPlatform.enabled.is_(True))
                .order_by(JobPlatform.sort_order.asc())
                .first()
            )
    if platform is not None and not platform.enabled:
        return {"success": False, "message": f"平台「{platform.name}」已停用，请选择其他平台。"}
    if platform is None:
        return {
            "success": False,
            "message": "没有匹配到启用的就业平台，请先告诉我要投递哪个平台（可说“看看有哪些就业平台”）。",
        }

    status = (args.get("status") or "todo").strip()
    if status not in APPLICATION_STATUSES:
        status = "todo"
    now = datetime.now(timezone.utc).replace(tzinfo=None)
    app = JobApplication(
        user_id=user.id,
        platform_id=platform.id,
        platform_name=platform.name,
        job_title=job_title[:120],
        company=(args.get("company") or "").strip()[:120] or None,
        city=(args.get("city") or "").strip()[:60] or None,
        status=status,
        source="recommend",
        resume_filename=(args.get("resume_filename") or "").strip()[:255] or None,
        note=(args.get("note") or "").strip()[:500] or None,
        applied_at=now if status != "todo" else None,
        created_at=now,
        updated_at=now,
    )
    db.add(app)
    db.commit()
    db.refresh(app)
    entry = platform.entry_url or ""
    return {
        "success": True,
        "application": _application_dict(app),
        "entry_url": entry,
        "message": (
            f"已为你在「{platform.name}」创建投递任务：{job_title}"
            + (f"（{app.company}）" if app.company else "")
            + f"，当前状态：{STATUS_LABELS.get(status, status)}。"
            + "可前往平台入口完成投递，之后告诉我“把这条投递改成已投递”即可更新状态。"
        ),
    }


def _update_job_application_status(db: Session, args: dict, user: User) -> dict:
    app_id = args.get("application_id")
    status = (args.get("status") or "").strip()
    if not app_id:
        return {"success": False, "message": "请提供要更新的投递记录 ID（可先问“我的投递有哪些”）。"}
    if status not in APPLICATION_STATUSES:
        return {
            "success": False,
            "message": f"投递状态不合法，可选：{'、'.join(f'{k}({v})' for k, v in STATUS_LABELS.items())}。",
        }
    try:
        app = (
            db.query(JobApplication)
            .filter(JobApplication.id == int(app_id), JobApplication.user_id == user.id)
            .first()
        )
    except (TypeError, ValueError):
        app = None
    if app is None:
        return {"success": False, "message": "没找到属于你的这条投递记录，请确认记录 ID。"}
    app.status = status
    now = datetime.now(timezone.utc).replace(tzinfo=None)
    if status != "todo" and app.applied_at is None:
        app.applied_at = now
    if args.get("note") is not None:
        app.note = (str(args.get("note")) or "").strip()[:500] or None
    app.updated_at = now
    db.commit()
    db.refresh(app)
    return {
        "success": True,
        "application": _application_dict(app),
        "message": f"已将「{app.job_title}」的投递状态更新为「{STATUS_LABELS.get(status, status)}」。",
    }


# ============ 阶段五：简历工具（生成草稿 / 导出文件 / 岗位匹配） ============

def _match_summary(match: dict) -> dict:
    return {
        "job": match["job"],
        "score": match["score"],
        "level": match["level"],
        "dims": [{"label": d["label"], "score": d["score"], "weight": d["weight"], "note": d["note"]} for d in match["dims"]],
        "hits": match.get("hits", []),
        "gaps": match.get("gaps", []),
        "suggest": match.get("suggest", []),
        "tips": match.get("tips", []),
    }


def _match_jobs(db: Session, args: dict, user: User) -> dict:
    """岗位匹配：给了岗位就按四维加权算匹配分；没给就按学生档案在岗位库里挑最合适的若干个。"""
    profile = resume_export.collect_profile(db, user)
    industry = (args.get("industry") or "").strip() or None
    job_key = (args.get("job_key") or "").strip() or None
    custom_job = (args.get("custom_job") or "").strip() or None
    try:
        top_n = int(args.get("top_n") or 5)
    except (TypeError, ValueError):
        top_n = 5
    top_n = max(1, min(top_n, 10))

    if job_key or custom_job or industry:
        match = resume_export.evaluate(profile, industry, job_key, custom_job)
        summary = _match_summary(match)
        return {
            "success": True,
            "target": summary["job"],
            "score": summary["score"],
            "level": summary["level"],
            "dims": summary["dims"],
            "hits": summary["hits"],
            "gaps": summary["gaps"],
            "suggest": summary["suggest"],
            "tips": summary["tips"],
            "message": (
                f"目标岗位「{summary['job']['label']}」（{summary['job']['industry_label']}）"
                f"匹配度 {summary['score']} 分（{summary['level']}）。"
                + (f"最需要补齐：{'、'.join(summary['gaps'][:3])}。" if summary["gaps"] else "")
            ),
        }

    scored: list[dict] = []
    for ind_key, ind in resume_export.INDUSTRIES.items():
        for job in ind["jobs"]:
            m = resume_export.evaluate(profile, ind_key, job["key"])
            scored.append({
                "job_key": job["key"],
                "label": job["label"],
                "industry": ind_key,
                "industry_label": ind["label"],
                "score": m["score"],
                "level": m["level"],
                "hits": m.get("hits", [])[:5],
                "gaps": m.get("gaps", [])[:5],
            })
    scored.sort(key=lambda x: x["score"], reverse=True)
    top = scored[:top_n]
    return {
        "success": True,
        "total": len(scored),
        "matches": top,
        "message": (
            "按你的档案，匹配度最高的岗位是："
            + "；".join(f"{m['label']}（{m['score']} 分）" for m in top[:3])
            + f"。共评估 {len(scored)} 个岗位，可让我针对某个岗位生成简历。"
            if top else "岗位库为空，暂时无法匹配。"
        ),
    }


def _generate_resume(db: Session, args: dict, user: User) -> dict:
    """生成简历草稿（只出内容结构、不落盘）：确认后再调用 export_resume 导出文件。"""
    industry = (args.get("industry") or "").strip() or None
    job_key = (args.get("job_key") or "").strip() or None
    custom_job = (args.get("custom_job") or "").strip() or None
    template_key = (args.get("template_key") or "classic").strip() or "classic"
    objective = (args.get("objective") or "").strip() or None

    try:
        profile = resume_export.collect_profile(db, user)
        match = resume_export.evaluate(profile, industry, job_key, custom_job)
        target = resume_export.find_job(industry, job_key or match["job"]["key"], custom_job)
        template = resume_export.TEMPLATE_MAP.get(template_key) or resume_export.TEMPLATES[0]
        sections = resume_export.build_sections(profile, target, match, template)
        if objective:
            sections = [
                resume_export.Section(key=s.key, title=s.title, entries=[resume_export.Entry(lines=[objective])])
                if s.key == "self" else s
                for s in sections
            ]
    except Exception as exc:  # 档案读取 / 模板渲染失败给出可读提示
        return {"success": False, "message": f"生成简历草稿失败：{exc}"}

    def _entry(e) -> dict:
        return {"head": e.head, "meta": e.meta, "lines": e.lines[:6], "chips": e.chips[:12], "tail": e.tail}

    preview = [
        {"key": s.key, "title": s.title, "entries": [_entry(e) for e in s.entries[:6]]}
        for s in sections
    ]
    return {
        "success": True,
        "target": {"key": target["key"], "label": target["label"],
                   "industry": target["industry"], "industry_label": target["industry_label"]},
        "template_key": template.get("key", template_key),
        "template_label": template.get("label", "经典简洁"),
        "score": match["score"],
        "level": match["level"],
        "hit_count": len([s for s in preview if s["entries"]]),
        "sections": preview,
        "gaps": match.get("gaps", []),
        "tips": match.get("tips", []),
        "message": (
            f"已按「{target['label']}」岗位生成简历草稿（匹配度 {match['score']} 分，"
            f"共 {len([s for s in preview if s['entries']])} 个板块有内容）。"
            "确认无误后告诉我「导出简历」，我会生成 PDF / Word 文件并存进「我的简历」。"
        ),
    }


def _export_resume(db: Session, args: dict, user: User) -> dict:
    """导出简历文件（docx / pdf），落盘到 uploads/documents 并登记到「我的简历」。"""
    fmt = (args.get("fmt") or "docx").strip().lower()
    if fmt not in ("docx", "pdf"):
        return {"success": False, "message": "导出格式只支持 docx 或 pdf。"}
    industry = (args.get("industry") or "").strip() or None
    job_key = (args.get("job_key") or "").strip() or None
    custom_job = (args.get("custom_job") or "").strip() or None
    template_key = (args.get("template_key") or "classic").strip() or "classic"
    objective = (args.get("objective") or "").strip() or None

    try:
        result = resume_export.generate(
            db, user,
            job_key=job_key, industry=industry, custom_job=custom_job,
            template_key=template_key, fmt=fmt, objective=objective,
        )
    except Exception as exc:
        return {"success": False, "message": f"简历导出失败：{exc}"}

    data: bytes = result["data"]
    try:
        _UPLOAD_DOCUMENTS.mkdir(parents=True, exist_ok=True)
        stamp = datetime.now().strftime("%Y%m%d%H%M%S")
        stored = f"resume_{user.id}_{stamp}.{result['format']}"
        (_UPLOAD_DOCUMENTS / stored).write_bytes(data)
        row = portfolio_service.create_resume(
            db, user,
            ResumeCreate(filename=result["filename"], url=f"/api/files/documents/{stored}", file_size=len(data)),
        )
        resume_id = row.id
    except Exception as exc:
        return {"success": False, "message": f"简历保存失败：{exc}"}

    match = result["match"]
    return {
        "success": True,
        "resume_id": resume_id,
        "filename": result["filename"],
        "format": result["format"],
        "size": len(data),
        "url": f"/api/files/documents/{stored}",
        "match": {"score": match["score"], "level": match["level"], "job": match["job"]},
        "sections": result.get("sections", []),
        "message": (
            f"已生成并保存「{result['filename']}」（{result['format'].upper()}，{len(data)} 字节），"
            f"匹配岗位「{match['job']['label']}」{match['score']} 分。"
            "已放进「成长档案 → 个人简历 → 我的简历」，可以直接去投递。"
        ),
    }


def _query_gig_jobs(db: Session, args: dict, user: User) -> dict:
    """公开兼职 / 外包信息（已审核的 gig 类条目）。"""
    keyword = (args.get("keyword") or args.get("q") or "").strip()
    try:
        limit = int(args.get("limit") or 10)
    except (TypeError, ValueError):
        limit = 10
    limit = max(1, min(limit, 20))

    query = db.query(ExternalFeedItem).filter(
        ExternalFeedItem.review_status == "approved",
        ExternalFeedItem.source_type == "gig",
    )
    if keyword:
        like = f"%{keyword}%"
        query = query.filter((ExternalFeedItem.title.like(like)) | (ExternalFeedItem.summary.like(like)))
    rows = query.order_by(
        ExternalFeedItem.is_highlight.desc(),
        ExternalFeedItem.published_at.desc(),
        ExternalFeedItem.id.desc(),
    ).limit(limit).all()
    gigs = [
        {
            "id": n.id,
            "title": n.title,
            "summary": (n.summary or "")[:120],
            "link": n.link,
            "source_name": n.source_name,
            "is_highlight": bool(n.is_highlight),
            "published_at": _fmt_time(n.published_at),
        }
        for n in rows
    ]
    return {
        "success": True,
        "total": len(gigs),
        "gigs": gigs,
        "message": (
            f"共找到 {len(gigs)} 条公开兼职 / 外包信息，可到「成长档案 → 个人简历 → 兼职接单」查看并跳转原平台。"
            if gigs else "暂未找到匹配的兼职信息，可稍后再看或换关键词。"
        ),
    }
