"""pytest 共享基建（p3_1 测试补课）。

关键时序（顺序不可颠倒）：
1. 将 backend 加入 sys.path；
2. 注入 fake magic 模块（CI 无 libmagic，upload 校验用可配置 fake）；
3. 设置环境变量（app.core.config / app.core.database 为模块级单例，
   必须在 import 任何 app.* 模块之前完成，否则 import 即抛异常）；
4. 之后才允许 import app 模块。
"""
import os
import sys
import types
import uuid
from pathlib import Path

BACKEND_DIR = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(BACKEND_DIR))

# 测试库绝对路径：SQLite URL 用绝对路径，保证从任意 cwd 运行结果一致（CI 友好）
TEST_DB = BACKEND_DIR / "tests" / "test.db"
TEST_DB.parent.mkdir(parents=True, exist_ok=True)

# ── 1. fake magic（app/api/upload.py 在函数体内 import magic） ────────────
_MAGIC_STATE = {"mime": "image/png"}


def _fake_from_buffer(content: bytes, mime: bool = False) -> str:
    return _MAGIC_STATE["mime"]


_fake_magic = types.ModuleType("magic")
_fake_magic.from_buffer = _fake_from_buffer
sys.modules["magic"] = _fake_magic

# ── 2. 环境变量（先于 app.* 导入） ────────────────────────────────────────
os.environ["TESTING"] = "1"
os.environ["ENV"] = "development"
os.environ["SECRET_KEY"] = "test-secret-key-0123456789abcdef0123456789abcdef"
os.environ["DATABASE_URL"] = f"sqlite:///{TEST_DB.as_posix()}"
# 必须同步覆盖迁移连接串：只改 DATABASE_URL 的话，MIGRATION_DATABASE_URL 会从
# .env 读到真实的 MySQL DDL 账号，于是 pytest 的迁移与 schema 对账会直接打到
# **生产库**（并可能执行 ALTER TABLE）。两行必须成对出现。
os.environ["MIGRATION_DATABASE_URL"] = f"sqlite:///{TEST_DB.as_posix()}"
os.environ.setdefault("LLM_API_KEY", "test-llm-key")

# ── 3. 之后才导入 app 模块 ────────────────────────────────────────────────
import pytest  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

from app.core.database import SessionLocal  # noqa: E402
from app.core.security import hash_password  # noqa: E402
from app.main import app  # noqa: E402
from app.models.notification import Notification  # noqa: E402
from app.models.feedback import Feedback  # noqa: E402
from app.models.conversation import Conversation, ConversationMessage  # noqa: E402
from app.models.crisis import AIDialogSummary, CrisisIntervention  # noqa: E402
from app.models.approval import ApprovalInstance, ApprovalStep  # noqa: E402
from app.models.agent_audit import AgentToolCall, MessageCitation  # noqa: E402
from app.models.message import (  # noqa: E402
    Message,
    MessageSessionHidden,
    MessageSessionPin,
)
from app.models.profile import StudentProfileSnapshot  # noqa: E402
from app.models.leave import LeaveRequest  # noqa: E402
from app.models.teacher_task import TeacherTask  # noqa: E402
from app.models.care_record import CareRecord  # noqa: E402
from app.models.teacher_portfolio import TeacherPortfolioItem  # noqa: E402
from app.models.peer_survey import PeerSurvey, PeerSurveyResponse  # noqa: E402
from app.models.care_center import CareEvent, HomeVisitRecord, PraiseRecord  # noqa: E402
from app.models.guardian import (  # noqa: E402
    Guardian,
    GuardianContactLog,
    GuardianShareLink,
)
from app.models.learning_event import LearningEvent  # noqa: E402
from app.models.help_request import HelpRequest  # noqa: E402
from app.models.proactive import ProactiveAction  # noqa: E402
from app.models.academic import Grade, Exam, StudentSemesterGoal  # noqa: E402
from app.models.academic import College, Major, ClassGroup, Course  # noqa: E402
from app.models.academic_warning import AcademicWarning  # noqa: E402
from app.models.retake import RetakeIntent  # noqa: E402
from app.models.study_session import StudySession  # noqa: E402
from app.models.plan import DailyPresence, PlanCheckin, PlanTask, StudyPlan  # noqa: E402
from app.models.emotion import EmotionRecord  # noqa: E402
from app.models.user import User, UserRole  # noqa: E402
from app.utils.rate_limiter import reset_rate_limiter  # noqa: E402

# 写请求统一携带的 CSRF 头（axios 前端侧自动注入，测试侧复现同一契约）
CSRF_HEADER = {"X-Requested-With": "XMLHttpRequest"}


@pytest.fixture(scope="session", autouse=True)
def client():
    """session 级 TestClient：任何测试跑之前先触发 lifespan（建表+种子），
    纯函数级单测（工具/引擎）也依赖种子数据与表结构。"""
    if TEST_DB.exists():
        TEST_DB.unlink()
    with TestClient(app) as c:
        yield c
    reset_rate_limiter()


@pytest.fixture()
def db():
    """共享数据库会话（测试内直接操作数据用）。"""
    session = SessionLocal()
    try:
        yield session
    finally:
        session.close()


@pytest.fixture()
def set_magic_mime():
    """切换 fake magic 返回的 MIME（测 MIME 校验/503 分支），用后自动还原。"""
    saved = _MAGIC_STATE["mime"]

    def _set(mime: str) -> None:
        _MAGIC_STATE["mime"] = mime

    yield _set
    _MAGIC_STATE["mime"] = saved


@pytest.fixture()
def make_user(db):
    """创建指定角色用户（默认已改密、固定口令 TestPass123），测试后清理。"""
    created = []

    def _make(role: UserRole = UserRole.STUDENT, password_changed: bool = True,
              tutor_id: int | None = None, name: str | None = None) -> User:
        uname = f"{role.value}_{uuid.uuid4().hex[:8]}"
        u = User(
            username=uname,
            password_hash=hash_password("TestPass123"),
            name=name or f"测试用户{uname[-4:]}",
            role=role,
            tutor_id=tutor_id,
            password_changed=password_changed,
        )
        db.add(u)
        db.commit()
        db.refresh(u)
        created.append(u)
        return u

    yield _make
    # 级联清理：先删关联数据（通知/会话/危机/画像），否则 User 删除时
    # ORM 尝试将子表 FK 置 NULL 触发 NOT NULL 约束失败，且残留画像
    # 会因 sqlite 主键复用污染后续用例。
    for u in created:
        u = db.get(User, u.id)
        if u:
            db.query(Notification).filter(Notification.user_id == u.id).delete()
            db.query(Feedback).filter(Feedback.user_id == u.id).delete()
            msg_ids = db.query(ConversationMessage.id).filter(
                ConversationMessage.conversation_id.in_(
                    db.query(Conversation.id).filter(Conversation.user_id == u.id)
                )
            )
            db.query(MessageCitation).filter(MessageCitation.message_id.in_(msg_ids)).delete(synchronize_session=False)
            db.query(ConversationMessage).filter(
                ConversationMessage.conversation_id.in_(
                    db.query(Conversation.id).filter(Conversation.user_id == u.id)
                )
            ).delete(synchronize_session=False)
            db.query(Conversation).filter(Conversation.user_id == u.id).delete()
            db.query(AgentToolCall).filter(AgentToolCall.user_id == u.id).delete()
            # 私信表：双向都要清。sqlite 删除后主键会复用，残留的 (sender, receiver)
            # 会命中后续用例新建的同 id 用户，导致「精确计数」断言误判（历史坑）。
            db.query(Message).filter(
                (Message.sender_id == u.id) | (Message.receiver_id == u.id)
            ).delete(synchronize_session=False)
            db.query(MessageSessionPin).filter(MessageSessionPin.user_id == u.id).delete()
            db.query(MessageSessionHidden).filter(MessageSessionHidden.user_id == u.id).delete()
            alert_ids = db.query(AIDialogSummary.id).filter(AIDialogSummary.student_id == u.id)
            db.query(CrisisIntervention).filter(
                CrisisIntervention.alert_id.in_(alert_ids)
            ).delete(synchronize_session=False)
            db.query(AIDialogSummary).filter(AIDialogSummary.student_id == u.id).delete()
            instance_ids = db.query(ApprovalInstance.id).filter(
                ApprovalInstance.applicant_id == u.id
            )
            db.query(ApprovalStep).filter(
                ApprovalStep.instance_id.in_(instance_ids)
            ).delete(synchronize_session=False)
            db.query(ApprovalInstance).filter(ApprovalInstance.applicant_id == u.id).delete()
            db.query(AgentToolCall).filter(AgentToolCall.conversation_id.is_(None), AgentToolCall.user_id == u.id).delete()
            db.query(StudentProfileSnapshot).filter(
                StudentProfileSnapshot.student_id == u.id
            ).delete()
            # 教师端 P0 表：无 FK 约束但同样会因 sqlite 主键复用污染后续用例
            db.query(TeacherTask).filter(TeacherTask.teacher_id == u.id).delete()
            db.query(TeacherTask).filter(TeacherTask.student_id == u.id).delete()
            db.query(CareRecord).filter(CareRecord.teacher_id == u.id).delete()
            db.query(CareRecord).filter(CareRecord.student_id == u.id).delete()
            db.query(TeacherPortfolioItem).filter(TeacherPortfolioItem.teacher_id == u.id).delete()
            db.query(PeerSurveyResponse).filter(PeerSurveyResponse.target_teacher_id == u.id).delete()
            db.query(PeerSurvey).filter(PeerSurvey.created_by == u.id).delete()
            db.query(CareEvent).filter(CareEvent.teacher_id == u.id).delete()
            db.query(CareEvent).filter(CareEvent.student_id == u.id).delete()
            db.query(HomeVisitRecord).filter(HomeVisitRecord.teacher_id == u.id).delete()
            db.query(HomeVisitRecord).filter(HomeVisitRecord.student_id == u.id).delete()
            db.query(PraiseRecord).filter(PraiseRecord.teacher_id == u.id).delete()
            db.query(PraiseRecord).filter(PraiseRecord.student_id == u.id).delete()
            db.query(GuardianShareLink).filter(
                GuardianShareLink.log_id.in_(
                    db.query(GuardianContactLog.id).filter(GuardianContactLog.teacher_id == u.id)
                )
            ).delete(synchronize_session=False)
            db.query(GuardianContactLog).filter(GuardianContactLog.teacher_id == u.id).delete()
            db.query(GuardianContactLog).filter(GuardianContactLog.student_id == u.id).delete()
            db.query(Guardian).filter(Guardian.student_id == u.id).delete()
            db.query(LearningEvent).filter(LearningEvent.actor_id == u.id).delete()
            db.query(HelpRequest).filter(HelpRequest.student_id == u.id).delete()
            db.query(HelpRequest).filter(HelpRequest.teacher_id == u.id).delete()
            db.query(LeaveRequest).filter(LeaveRequest.student_id == u.id).delete()
            db.query(ProactiveAction).filter(ProactiveAction.student_id == u.id).delete()
            # 每日出勤与情绪记录没有 FK，sqlite 主键复用会污染后续用例的 streak/情绪统计
            db.query(DailyPresence).filter(DailyPresence.student_id == u.id).delete()
            db.query(EmotionRecord).filter(EmotionRecord.user_id == u.id).delete()
            db.query(AcademicWarning).filter(AcademicWarning.student_id == u.id).delete()
            db.query(RetakeIntent).filter(RetakeIntent.student_id == u.id).delete()
            db.query(StudentSemesterGoal).filter(StudentSemesterGoal.student_id == u.id).delete()
            db.query(StudySession).filter(StudySession.student_id == u.id).delete()
            # 计划/任务/打卡没有 FK 级联到用户，SQLite 主键复用会污染后续用例
            plan_ids = [
                plan_id
                for (plan_id,) in db.query(StudyPlan.id).filter(StudyPlan.student_id == u.id).all()
            ]
            db.query(PlanCheckin).filter(PlanCheckin.student_id == u.id).delete()
            if plan_ids:
                db.query(PlanTask).filter(PlanTask.plan_id.in_(plan_ids)).delete(synchronize_session=False)
                db.query(PlanCheckin).filter(PlanCheckin.plan_id.in_(plan_ids)).delete(synchronize_session=False)
                db.query(StudyPlan).filter(StudyPlan.id.in_(plan_ids)).delete(synchronize_session=False)
            db.query(Grade).filter(Grade.student_id == u.id).delete()
            db.query(Exam).filter(Exam.student_id == u.id).delete()
            db.delete(u)
    db.commit()


@pytest.fixture()
def academic_class(db):
    """为学业相关测试创建独立学院/专业/班级，测试结束清理课程与组织。"""
    suffix = uuid.uuid4().hex[:8]
    college = College(name=f"测试学院{suffix}", code=f"C{suffix}")
    db.add(college)
    db.commit()
    db.refresh(college)
    major = Major(college_id=college.id, name=f"测试专业{suffix}", code=f"M{suffix}")
    db.add(major)
    db.commit()
    db.refresh(major)
    class_group = ClassGroup(major_id=major.id, name=f"测试班{suffix}", grade=2024)
    db.add(class_group)
    db.commit()
    db.refresh(class_group)
    yield {
        "suffix": suffix,
        "college": college,
        "major": major,
        "class_group": class_group,
    }
    db.query(Course).filter(Course.class_group_id == class_group.id).delete()
    db.query(User).filter(User.class_group_id == class_group.id).update(
        {User.class_group_id: None}, synchronize_session=False
    )
    db.commit()
    db.delete(class_group)
    db.delete(major)
    db.delete(college)
    db.commit()


@pytest.fixture()
def login_token(client, make_user):
    """创建已改密用户并登录，返回 {user, token, headers}。"""

    def _make(role: UserRole = UserRole.STUDENT) -> dict:
        user = make_user(role=role)
        resp = client.post(
            "/api/auth/login",
            json={"username": user.username, "password": "TestPass123"},
            headers=CSRF_HEADER,
        )
        assert resp.status_code == 200, f"登录失败: {resp.text}"
        token = resp.json()["access_token"]
        return {
            "user": user,
            "token": token,
            "headers": {"Authorization": f"Bearer {token}"},
        }

    return _make


@pytest.fixture()
def seed_login(client):
    """登录 seed 内置账号（密码 123456/admin123），返回 Bearer 头。"""

    def _make(username: str = "2024001", password: str = "123456") -> dict:
        resp = client.post(
            "/api/auth/login",
            json={"username": username, "password": password},
            headers=CSRF_HEADER,
        )
        assert resp.status_code == 200, f"登录失败: {resp.text}"
        token = resp.json()["access_token"]
        return {"token": token, "headers": {"Authorization": f"Bearer {token}"}}

    return _make


@pytest.fixture()
def captcha_challenge(client):
    """获取一个有效的图形验证码（id + 明文 code），供需要验证码的接口测试使用。

    验证码一次性使用（_verify_captcha 会从内存移除），故每次请求前都要重新取。
    """
    from app.api.auth import _captcha_store

    def _get() -> dict:
        resp = client.get("/api/auth/captcha")
        assert resp.status_code == 200, f"获取验证码失败: {resp.text}"
        cid = resp.json()["captcha_id"]
        code = _captcha_store.get(cid)[0]
        return {"captcha_id": cid, "captcha_code": code}

    return _get


@pytest.fixture()
def api(client):
    """写请求自动附加 CSRF 头，规避共享 cookie jar 触发的 CSRF 拦截。"""

    class Api:
        @staticmethod
        def _merge(headers):
            h = dict(CSRF_HEADER)
            if headers:
                h.update(headers)
            return h

        def post(self, path, json=None, headers=None, files=None, data=None):
            return client.post(
                path, json=json, headers=self._merge(headers), files=files, data=data
            )

        def put(self, path, json=None, headers=None, files=None, data=None):
            return client.put(
                path, json=json, headers=self._merge(headers), files=files, data=data
            )

        def patch(self, path, json=None, headers=None):
            return client.patch(path, json=json, headers=self._merge(headers))

        def delete(self, path, headers=None):
            return client.delete(path, headers=self._merge(headers))

        def get(self, path, headers=None, params=None):
            return client.get(path, headers=headers, params=params)

    return Api()


@pytest.fixture(autouse=True)
def _per_test_reset(client):
    """每个用例前清空限流桶与共享 cookie jar。

    关键：client 为 session 级共享，前一用例登录（seed_login/login_token）
    留下的 campus_token 会让后续未带 Authorization 的用例以他人身份执行，
    产生 401/403 误判；限流桶同样需要跨用例隔离。
    """
    client.cookies.clear()
    reset_rate_limiter()
    yield
    client.cookies.clear()
    reset_rate_limiter()