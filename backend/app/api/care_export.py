"""关怀与求助记录导出：CSV（UTF-8 BOM，Excel 直接打开不乱码）。"""
from __future__ import annotations

import csv
import io

from fastapi import APIRouter, Depends, Query
from fastapi.responses import Response
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import require_role
from app.models.care_center import CareEvent, HomeVisitRecord, PraiseRecord
from app.models.help_request import HelpRequest
from app.models.user import User, UserRole
from app.utils.enum_helpers import safe_enum_val

router = APIRouter(prefix="/api/care-center/export", tags=["关怀导出"])

_admin = require_role(UserRole.ADMIN)

EVENT_TYPE_LABEL = {"birthday": "生日关怀", "difficulty": "困难学生", "academic": "学业预警", "other": "其他"}
VISIT_METHOD_LABEL = {"home": "实地家访", "phone": "电话", "video": "视频", "school": "校内约谈家长", "other": "其他"}
PRAISE_TYPE_LABEL = {"praise": "表扬", "badge": "徽章"}
HELP_CATEGORY_LABEL = {
    "academic": "学业困扰", "life": "生活困难", "mental": "心理情绪",
    "relation": "人际关系", "other": "其他",
}
HELP_STATUS_LABEL = {"pending": "待受理", "processing": "处理中", "resolved": "已办结"}
AI_LEVEL_LABEL = {"severe": "高危", "moderate": "中危", "mild": "轻度"}


def _student_names(db: Session, ids: set[int]) -> dict[int, str]:
    ids = {i for i in ids if i}
    if not ids:
        return {}
    return dict(db.query(User.id, User.name).filter(User.id.in_(ids)).all())


def _csv_response(filename: str, headers: list[str], rows: list[list]) -> Response:
    buf = io.StringIO()
    writer = csv.writer(buf)
    writer.writerow(headers)
    writer.writerows(rows)
    content = ("\ufeff" + buf.getvalue()).encode("utf-8")
    return Response(
        content=content,
        media_type="text/csv; charset=utf-8",
        headers={"Content-Disposition": f'attachment; filename="{filename}"'},
    )


@router.get("/events.csv")
def export_events(
    user: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    rows = db.query(CareEvent).order_by(CareEvent.event_date.desc(), CareEvent.id.desc()).all()
    names = _student_names(db, {r.student_id for r in rows})
    data = []
    for r in rows:
        source = "AI" if (r.title or "").startswith("AI ") else "系统" if r.auto_generated else "人工"
        method = r.care_method or (
            "AI 关怀" if (r.title or "").startswith("AI ")
            else {"birthday": "生日关怀", "academic": "学业帮扶", "difficulty": "心理疏导"}.get(
                safe_enum_val(r.event_type), "谈心谈话"
            )
        )
        data.append([
            str(r.event_date), names.get(r.student_id, ""),
            EVENT_TYPE_LABEL.get(safe_enum_val(r.event_type), safe_enum_val(r.event_type)),
            method,
            r.title, r.note or "", "已完成" if safe_enum_val(r.status) == "done" else "待处理",
            source,
        ])
    return _csv_response(
        "care-events.csv",
        ["日期", "学生", "类型", "关怀方式", "标题", "内容", "状态", "来源"],
        data,
    )


@router.get("/visits.csv")
def export_visits(
    user: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    rows = (
        db.query(HomeVisitRecord)
        .filter(HomeVisitRecord.is_deleted.is_(False))
        .order_by(HomeVisitRecord.visit_date.desc(), HomeVisitRecord.id.desc())
        .all()
    )
    names = _student_names(db, {r.student_id for r in rows})
    data = [
        [
            str(r.visit_date), names.get(r.student_id, ""),
            VISIT_METHOD_LABEL.get(safe_enum_val(r.method), safe_enum_val(r.method)),
            r.content, r.follow_up or "",
            "已回访" if safe_enum_val(r.follow_up_status) == "done" else "待回访",
        ]
        for r in rows
    ]
    return _csv_response(
        "care-visits.csv",
        ["家访日期", "学生", "方式", "家访内容", "后续计划", "回访状态"],
        data,
    )


@router.get("/praises.csv")
def export_praises(
    user: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    rows = (
        db.query(PraiseRecord)
        .filter(PraiseRecord.is_deleted.is_(False))
        .order_by(PraiseRecord.occurred_on.desc(), PraiseRecord.id.desc())
        .all()
    )
    names = _student_names(db, {r.student_id for r in rows})
    data = [
        [
            str(r.occurred_on or ""), names.get(r.student_id, ""),
            PRAISE_TYPE_LABEL.get(safe_enum_val(r.praise_type), safe_enum_val(r.praise_type)),
            r.badge_name or "", r.reason,
        ]
        for r in rows
    ]
    return _csv_response(
        "care-praises.csv",
        ["日期", "学生", "类型", "称号", "表扬事由"],
        data,
    )


@router.get("/help.csv")
def export_help_requests(
    status: str | None = Query(None),
    user: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    query = db.query(HelpRequest).filter(HelpRequest.is_deleted.is_(False))
    if status:
        query = query.filter(HelpRequest.status == status)
    rows = query.order_by(HelpRequest.created_at.desc()).all()
    names = _student_names(db, {r.student_id for r in rows})
    data = []
    for r in rows:
        if r.anonymous:
            student = "匿名"
        else:
            student = names.get(r.student_id, "")
        handle_mode = "AI 自动办结" if r.ai_handled else "转人工" if r.ai_level in ("moderate", "severe") else "未分诊"
        data.append([
            r.created_at.strftime("%Y-%m-%d %H:%M") if r.created_at else "",
            student,
            HELP_CATEGORY_LABEL.get(r.category, r.category),
            r.content,
            AI_LEVEL_LABEL.get(r.ai_level or "", ""),
            r.ai_reason or "",
            handle_mode,
            r.reply or "",
            HELP_STATUS_LABEL.get(safe_enum_val(r.status), safe_enum_val(r.status)),
        ])
    return _csv_response(
        "care-help-requests.csv",
        ["提交时间", "学生", "类别", "求助内容", "AI等级", "AI依据", "处理方式", "回复", "状态"],
        data,
    )


@router.get("/psychology.csv")
def export_psychology(
    user: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    from app.api.care_psychology import _overview_rows

    rows = _overview_rows(db)
    data = [
        [
            r["name"], r["username"], r["class_name"], r["risk_label"],
            r["risk_score"], r["psychological_risk"], r["snapshot_date"] or "",
            r["last_emotion_label"] or "", r["checkin_7d"], r["checkin_30d"],
            r["process_label"], r["alert_summary"] or "",
        ]
        for r in rows
    ]
    return _csv_response(
        "care-psychology-ledger.csv",
        ["学生", "学号", "班级", "风险等级", "综合风险", "心理风险", "最近评估", "最近情绪", "7天打卡", "30天打卡", "处理进度", "最新预警"],
        data,
    )