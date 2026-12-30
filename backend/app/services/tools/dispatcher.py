"""execute_tool 收口：按工具名分发到各域 handler，统一限流 + 结果脱敏。"""

from app.core.database import SessionLocal
from app.models.user import User, UserRole

from .definitions import TEACHER_TOOL_DEFINITIONS, TOOL_DEFINITIONS
from .community import (
    _create_community_post,
    _query_community_posts,
    _query_portfolio,
    _query_resources,
)
from .lost_found import _create_lost_found, _search_lost_found
from .career import (
    _create_job_application,
    _export_resume,
    _generate_resume,
    _match_jobs,
    _query_gig_jobs,
    _query_job_platforms,
    _query_my_applications,
    _recommend_job_notices,
    _update_job_application_status,
)
from .emotion import _query_emotion_habits, _record_emotion
from .plan import (
    _query_plan_overview,
    _query_plan_stages,
    _query_profile_overview,
    _query_study_room,
    _submit_plan_stage,
)
from .sanitize import _check_tool_rate_limit, _sanitize_tool_result
from .student import (
    _analyze_grades,
    _analyze_growth,
    _analyze_schedule,
    _confirm_growth_record,
    _create_growth_record,
    _create_help_request,
    _create_leave,
    _query_announcements,
    _query_exams,
    _query_grades,
    _query_knowledge,
    _query_materials,
    _query_my_help_requests,
    _query_sceneries,
    _query_schedule,
    _submit_feedback,
    _submit_service_request,
    _update_project_stage,
)
from .ui_action import _ui_navigate, _ui_open_dialog, _ui_prefill_form
from .teacher import (
    _analyze_leave,
    _approve_leave,
    _create_care_record,
    _create_portfolio_item,
    _create_teacher_schedule,
    _create_teacher_task,
    _publish_class_announcement,
    _query_care_calendar,
    _query_care_records,
    _query_crisis_alerts,
    _query_guardian_logs,
    _query_growth_stats,
    _query_help_requests,
    _query_learning_events,
    _query_messages_with_student,
    _query_my_courses,
    _query_my_portfolio,
    _query_my_survey_results,
    _query_teacher_notifications,
    _query_pending_leaves,
    _query_student_detail,
    _query_student_insight,
    _query_students,
    _query_teacher_schedules,
    _query_teacher_tasks,
    _reply_help_request,
    _resolve_crisis_alert,
    _send_message_to_student,
)




# 按角色可调用的工具名集合（由工具定义推导，避免手工维护两处清单）
_STUDENT_TOOL_NAMES = {t["function"]["name"] for t in TOOL_DEFINITIONS}
_TEACHER_TOOL_NAMES = {t["function"]["name"] for t in TEACHER_TOOL_DEFINITIONS}


async def execute_tool(name: str, args: dict, user: User, conv_id: int | None = None) -> dict:
    if not _check_tool_rate_limit(user.id):
        return {"error": "工具调用过于频繁，请稍后再试"}

    # 未知工具：直接拒绝（保持既有语义，先于角色门控）
    if name not in _STUDENT_TOOL_NAMES and name not in _TEACHER_TOOL_NAMES:
        return {"error": f"未知工具: {name}"}

    # 角色门控（纵深防御）：学生仅可调用学生端工具，教师/管理员仅可调用教师端工具。
    # 与 agent_service.chat 下发工具列表的口径保持一致，防止模型/Prompt 注入越权调用。
    allowed = _STUDENT_TOOL_NAMES if user.role == UserRole.STUDENT else _TEACHER_TOOL_NAMES
    if name not in allowed:
        return {"error": f"无权调用工具: {name}"}

    db = SessionLocal()
    try:
        handler = {
            "create_leave": _create_leave,
            "create_growth_record": _create_growth_record,
            "confirm_growth_record": _confirm_growth_record,
            "update_project_stage": lambda db, a, u: _update_project_stage(db, a, u, conv_id),
            "submit_service_request": _submit_service_request,
            "query_schedule": _query_schedule,
            "query_grades": _query_grades,
            "query_exams": _query_exams,
            "query_knowledge": _query_knowledge,
            "query_sceneries": _query_sceneries,
            "query_announcements": _query_announcements,
            "analyze_grades": _analyze_grades,
            "analyze_schedule": _analyze_schedule,
            "analyze_growth": _analyze_growth,
            # 失物招领
            "search_lost_found": _search_lost_found,
            "create_lost_found": _create_lost_found,
            # 学习计划 / 作品集 / 社区 / 资源 / 成长画像
            "query_plan_overview": _query_plan_overview,
            "query_study_room": _query_study_room,
            "query_plan_stages": _query_plan_stages,
            "submit_plan_stage": _submit_plan_stage,
            "query_portfolio": _query_portfolio,
            "query_community_posts": _query_community_posts,
            "create_community_post": _create_community_post,
            "query_resources": _query_resources,
            "query_profile_overview": _query_profile_overview,
            # 求助辅导员（学生 → 辅导员帮扶闭环）
            "create_help_request": _create_help_request,
            "query_my_help_requests": _query_my_help_requests,
            # 就业投递（求职中心）
            "query_job_platforms": _query_job_platforms,
            "recommend_job_notices": _recommend_job_notices,
            "query_my_applications": _query_my_applications,
            "create_job_application": _create_job_application,
            "update_job_application_status": _update_job_application_status,
            # 阶段五：简历 / 岗位匹配 / 兼职
            "match_jobs": _match_jobs,
            "generate_resume": _generate_resume,
            "export_resume": _export_resume,
            "query_gig_jobs": _query_gig_jobs,
            # 阶段五：情绪记录与节律
            "record_emotion": _record_emotion,
            "query_emotion_habits": _query_emotion_habits,
            # 阶段五：材料档案 / 意见反馈
            "query_materials": _query_materials,
            "submit_feedback": _submit_feedback,
            # 阶段五：接管 UI（只提议，需前端确认条）
            "ui_navigate": _ui_navigate,
            "ui_open_dialog": _ui_open_dialog,
            "ui_prefill_form": _ui_prefill_form,
            # 教师工具
            "query_pending_leaves": _query_pending_leaves,
            "analyze_leave": _analyze_leave,
            "query_students": _query_students,
            "query_crisis_alerts": _query_crisis_alerts,
            "resolve_crisis_alert": _resolve_crisis_alert,
            "send_message_to_student": _send_message_to_student,
            "approve_leave": _approve_leave,
            "query_student_detail": _query_student_detail,
            "query_growth_stats": _query_growth_stats,
            # 待办任务 / 侧写记录
            "query_teacher_tasks": _query_teacher_tasks,
            "create_teacher_task": _create_teacher_task,
            # 日程计划 / 班级公告
            "query_teacher_schedules": _query_teacher_schedules,
            "create_teacher_schedule": _create_teacher_schedule,
            "publish_class_announcement": _publish_class_announcement,
            "create_care_record": _create_care_record,
            "query_care_records": _query_care_records,
            # 成长档案 / 问卷互评 / 关怀中心 / 家校沟通
            "query_my_portfolio": _query_my_portfolio,
            "create_portfolio_item": _create_portfolio_item,
            "query_my_survey_results": _query_my_survey_results,
            "query_care_calendar": _query_care_calendar,
            "query_guardian_logs": _query_guardian_logs,
            # P2 底座：学情事件 / AI 学情诊断
            "query_learning_events": _query_learning_events,
            "query_student_insight": _query_student_insight,
            # 求助受理（学生求助 → 辅导员帮扶闭环）
            "query_help_requests": _query_help_requests,
            "reply_help_request": _reply_help_request,
            # 教学域（只读课表 / 任课教师）
            "query_my_courses": _query_my_courses,
            # 站内通知 / 消息查询（查询反馈闭环）
            "query_teacher_notifications": _query_teacher_notifications,
            "query_messages_with_student": _query_messages_with_student,
        }
        fn = handler.get(name)
        if not fn:
            return {"error": f"未知工具: {name}"}
        result = fn(db, args, user)
        if hasattr(result, '__await__'):
            result = await result
        # S5:统一脱敏后返回(学号移除、危机摘要/请假原因截断、列表限条、message 限长)
        return _sanitize_tool_result(name, result)
    finally:
        db.close()
