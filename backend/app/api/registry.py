"""统一路由注册表：全部 API Router 在此登记，main.py 只负责组装应用。"""
from fastapi import FastAPI

from app.api.auth import router as auth_router
from app.api.agent import router as agent_router
from app.api.campus import router as campus_router
from app.api.growth import router as growth_router
from app.api.academic import router as academic_router
from app.api.service import router as service_router
from app.api.leave import router as leave_router
from app.api.crisis import router as crisis_router
from app.api.teacher import router as teacher_router
from app.api.upload import router as upload_router
from app.api.files import router as files_router
from app.api.conversations import router as conversations_router
from app.api.messages import router as messages_router
from app.api.groups import router as groups_router
from app.api.announcement import router as announcement_router
from app.api.admin import router as admin_router
from app.api.knowledge import router as knowledge_router
from app.api.organization import router as organization_router
from app.api.notification import router as notification_router
from app.api.feedback import router as feedback_router
from app.api.setting import router as setting_router
from app.api.wechat_mp import router as wechat_mp_router
from app.api.grade_analysis import router as grade_analysis_router
from app.api.profile import router as profile_router
from app.api.lost_found import router as lost_found_router
from app.api.voice import router as voice_router
from app.api.plan import router as plan_router
from app.api.community import router as community_router
from app.api.portfolio import router as portfolio_router
from app.api.resources import router as resources_router
from app.api.feeds import router as feeds_router
from app.api.butler import router as butler_router
from app.api.emotions import router as emotions_router
from app.api.approval import router as approval_router
from app.api.material import router as material_router
from app.api.branding import router as branding_router
from app.api.care_record import router as care_record_router
from app.api.peer_survey import router as peer_survey_router
from app.api.care_center import router as care_center_router
from app.api.care_student import router as care_student_router
from app.api.care_psychology import router as care_psychology_router
from app.api.care_ai import router as care_ai_router
from app.api.care_export import router as care_export_router
from app.api.guardian import router as guardian_router
from app.api.help_request import router as help_request_router
from app.api.ml_training import router as ml_training_router
from app.api.badge import router as badge_router
from app.api.study_room import router as study_room_router
# 社交关系（关注 / 取关 / 通讯录 / 推荐 / 论坛互动消息）——
# 上一次改登记表时被顺手删掉，导致 /api/social/* 整片 404、关注按钮点了没反应
from app.api.social import router as social_router
# 跟进任务（请假 / 学业预警创建的公共待办）
from app.api.teacher_task import router as teacher_task_router
from app.api.teacher_ai import router as teacher_ai_router
# 实时推送（SSE）：工作台/工作量等数据的变更通知，取代首页 30 秒全量轮询
from app.api.realtime import router as realtime_router
from app.api.proactive import router as proactive_router
from app.api.agent_actions import router as agent_actions_router
from app.api.study_resource import router as study_resource_router
from app.api.mentor import router as mentor_router
from app.api.academic_warning import router as academic_warning_router
from app.api.curriculum import router as curriculum_router
from app.api.retake import router as retake_router
from app.api.external_platform import router as external_platform_router

# 业务模块路由：按领域聚合登记，新增模块在此追加一行即可
ROUTERS = [
    auth_router,
    agent_router,
    campus_router,
    growth_router,
    academic_router,
    service_router,
    leave_router,
    crisis_router,
    teacher_router,
    conversations_router,
    upload_router,
    files_router,
    messages_router,
    groups_router,
    announcement_router,
    admin_router,
    knowledge_router,
    organization_router,
    notification_router,
    feedback_router,
    setting_router,
    wechat_mp_router,
    grade_analysis_router,
    profile_router,
    lost_found_router,
    voice_router,
    plan_router,
    community_router,
    portfolio_router,
    resources_router,
    feeds_router,
    butler_router,
    emotions_router,
    approval_router,
    material_router,
    branding_router,
    care_record_router,
    peer_survey_router,
    care_center_router,
    care_student_router,
    care_psychology_router,
    care_ai_router,
    care_export_router,
    guardian_router,
    help_request_router,
    ml_training_router,
    badge_router,
    study_room_router,
    social_router,
    teacher_task_router,
    teacher_ai_router,
    realtime_router,
    proactive_router,
    agent_actions_router,
    study_resource_router,
    mentor_router,
    academic_warning_router,
    curriculum_router,
    retake_router,
    external_platform_router,
]


def include_all_routers(app: FastAPI) -> None:
    """集中注册全部业务路由。"""
    for router in ROUTERS:
        app.include_router(router)