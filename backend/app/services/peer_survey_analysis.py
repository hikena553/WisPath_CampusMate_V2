"""匿名问卷结果分析：优先大模型，失败时回退本地规则。

只使用聚合结果与匿名建议，不读取、不推理任何提交人身份。
"""
from __future__ import annotations

import json
import logging
from datetime import datetime, timezone

from sqlalchemy.orm import Session

from app.models.peer_survey import PeerSurvey
from app.services import peer_survey_service

logger = logging.getLogger(__name__)

_SCOPE_LABEL = {"college": "分院", "student": "学生"}


def _pct(value: int, total: int) -> float:
    return round(value / total * 100, 1) if total else 0.0


def _clean_list(raw: object, limit: int = 4) -> list[str]:
    if not isinstance(raw, list):
        return []
    out: list[str] = []
    for item in raw:
        text = str(item).strip()
        if text and text not in out:
            out.append(text[:160])
        if len(out) >= limit:
            break
    return out


def build_rule_analysis(data: dict) -> dict:
    title = data.get("title") or "问卷"
    target = data.get("target_name") or "未指定对象"
    scope = _SCOPE_LABEL.get(data.get("target_scope"), "对象")
    count = int(data.get("response_count") or 0)
    min_sample = int(data.get("min_sample") or 5)
    suggestions = data.get("suggestions") or []
    questions = [
        item for item in (data.get("questions") or []) if item.get("average") is not None
    ]
    generated_at = datetime.now(timezone.utc).isoformat()

    if not data.get("enough_sample") or not questions:
        return {
            "survey_id": data.get("survey_id"),
            "source": "rule",
            "summary": (
                f"「{title}」面向{scope}「{target}」目前收到 {count} 份答卷，"
                f"低于 {min_sample} 份统计门槛，暂不展示均分与分布。"
            ),
            "highlights": [f"当前有效答卷 {count} 份"],
            "risks": ["样本量不足，现有数据不足以形成稳定结论"],
            "actions": [
                f"继续邀请{scope}范围内的学生参与，至少达到 {min_sample} 份",
                "样本达标后再查看维度均分、分布与改进建议",
            ],
            "generated_at": generated_at,
        }

    ordered = sorted(questions, key=lambda item: float(item["average"]))
    low = ordered[0]
    high = ordered[-1]
    overall = float(data.get("overall_average") or 0)
    gap = round(float(high["average"]) - float(low["average"]), 2)

    total_hits = sum(int(item.get("response_count") or 0) for item in questions) or 1
    low_hits = sum(
        int((item.get("distribution") or {}).get("1", 0))
        + int((item.get("distribution") or {}).get("2", 0))
        for item in questions
    )
    high_hits = sum(
        int((item.get("distribution") or {}).get("4", 0))
        + int((item.get("distribution") or {}).get("5", 0))
        for item in questions
    )
    low_ratio = _pct(low_hits, total_hits)
    high_ratio = _pct(high_hits, total_hits)

    if overall >= 4.2:
        tone = "整体评价较高"
    elif overall >= 3.5:
        tone = "整体评价中等偏上"
    elif overall >= 3:
        tone = "整体评价中等"
    else:
        tone = "整体评价偏低"

    summary = (
        f"「{title}」面向{scope}「{target}」共收到 {count} 份有效答卷，"
        f"总体均分 {overall} 分（5 分制），{tone}。"
        f"最高维度为「{high['label']}」（{high['average']} 分），"
        f"最低维度为「{low['label']}」（{low['average']} 分）。"
    )

    highlights = [
        f"「{high['label']}」得分最高，为 {high['average']} 分",
        f"4–5 分正向反馈占比 {high_ratio}%",
        f"样本量 {count} 份，已达到统计门槛",
    ]
    if suggestions:
        highlights.append(f"共收到 {len(suggestions)} 条匿名建议")

    risks: list[str] = []
    if float(low["average"]) < 3.5:
        risks.append(f"「{low['label']}」均分 {low['average']}，是当前相对短板")
    if low_ratio >= 20:
        risks.append(f"1–2 分低分反馈占比 {low_ratio}%，需要关注具体原因")
    if gap >= 0.8:
        risks.append(f"维度间最大差距 {gap} 分，评价不够均衡")
    if count < 20:
        risks.append(f"样本量 {count} 份，结论的稳定性有限")
    if not risks:
        risks.append("暂无明显风险项，可保持当前做法")

    actions = [
        f"围绕「{low['label']}」制定 1 条可执行改进措施，并在下一周期复盘",
        f"保持「{high['label']}」的做法，沉淀为可复制经验",
        "将本次结果反馈给被评对象/分院，明确下一周期改进目标",
    ]
    if suggestions:
        actions.insert(
            2,
            f"整理 {len(suggestions)} 条匿名建议，优先处理被多次提到的具体问题",
        )

    return {
        "survey_id": data.get("survey_id"),
        "source": "rule",
        "summary": summary,
        "highlights": highlights[:4],
        "risks": risks[:4],
        "actions": actions[:4],
        "generated_at": generated_at,
    }


async def analyze(db: Session, survey: PeerSurvey) -> dict:
    data = peer_survey_service.aggregate(db, survey)
    fallback = build_rule_analysis(data)
    if not data.get("enough_sample") or not data.get("questions"):
        return fallback

    payload = {
        "title": data.get("title"),
        "target_scope": data.get("target_scope"),
        "target_name": data.get("target_name"),
        "response_count": data.get("response_count"),
        "overall_average": data.get("overall_average"),
        "questions": [
            {
                "label": item.get("label"),
                "average": item.get("average"),
                "max": item.get("max"),
                "response_count": item.get("response_count"),
                "distribution": item.get("distribution"),
            }
            for item in data.get("questions") or []
        ],
        "suggestions": (data.get("suggestions") or [])[:5],
    }
    prompt = (
        "你是高校匿名问卷分析助手。请只根据下面的聚合数据生成中文分析，"
        "不要推测填写人身份，不要编造数据。\n"
        "要求：\n"
        "1. summary 120 字以内，概括总体表现和维度差异；\n"
        "2. highlights 2–4 条主要发现；\n"
        "3. risks 1–3 条需要关注的问题，没有明显问题时写“暂无明显风险”；\n"
        "4. actions 2–4 条可执行的改进建议；\n"
        "5. 只输出 JSON，不要解释。格式："
        '{"summary":"...","highlights":["..."],"risks":["..."],"actions":["..."]}\n'
        f"聚合数据：{json.dumps(payload, ensure_ascii=False)}"
    )
    try:
        from app.services.llm_service import _parse_json_loose, complete

        raw = await complete(prompt, temperature=0.3, max_tokens=800)
        parsed = _parse_json_loose(raw) or {}
        summary = str(parsed.get("summary") or "").strip()
        if not summary:
            raise ValueError("模型未返回分析摘要")
        return {
            "survey_id": survey.id,
            "source": "ai",
            "summary": summary[:600],
            "highlights": _clean_list(parsed.get("highlights")) or fallback["highlights"],
            "risks": _clean_list(parsed.get("risks")) or fallback["risks"],
            "actions": _clean_list(parsed.get("actions")) or fallback["actions"],
            "generated_at": datetime.now(timezone.utc).isoformat(),
        }
    except Exception:
        logger.warning("问卷 AI 分析失败，使用本地规则兜底 survey=%s", survey.id, exc_info=True)
        return fallback