from datetime import date, datetime, timezone
from sqlalchemy import String, Text, Date, Integer, Boolean, DateTime, ForeignKey, Enum as SAEnum, UniqueConstraint
from sqlalchemy.orm import Mapped, mapped_column
import enum

from app.core.database import Base


class GoalStatus(str, enum.Enum):
    ACTIVE = "active"
    COMPLETED = "completed"
    PAUSED = "paused"


class PlanStatus(str, enum.Enum):
    ACTIVE = "active"
    COMPLETED = "completed"


class TaskStatus(str, enum.Enum):
    TODO = "todo"
    DOING = "doing"
    DONE = "done"


class TaskPriority(str, enum.Enum):
    HIGH = "high"
    MEDIUM = "medium"
    LOW = "low"


class TaskKind(str, enum.Enum):
    """任务形态：普通学习 / 平台练习 / 自测 / 小游戏。"""

    STUDY = "study"
    PRACTICE = "practice"
    QUIZ = "quiz"
    GAME = "game"


class TaskMetric(str, enum.Enum):
    """任务进度的计量方式。"""

    MINUTES = "minutes"
    COUNT = "count"
    SCORE = "score"
    TIMES = "times"


class StageStatus(str, enum.Enum):
    LOCKED = "locked"        # 未解锁（前一阶段未完成）
    ACTIVE = "active"        # 当前进行中
    SUBMITTED = "submitted"  # 已提交阶段成果，AI 评估完成
    DONE = "done"            # 已完成


class GrowthGoal(Base):
    """长期发展目标（个人中心成长画像 -> AI 成长地图/驾驶舱）"""

    __tablename__ = "growth_goals"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    goal_type: Mapped[str] = mapped_column(String(50), default="就业")  # 就业/考研/技能/证书/其他
    horizon: Mapped[str] = mapped_column(String(10), default="long", comment="short=短期目标，long=长期目标")
    title: Mapped[str] = mapped_column(String(200), comment="长期目标描述")
    target_date: Mapped[date | None] = mapped_column(Date, default=None)
    status: Mapped[GoalStatus] = mapped_column(SAEnum(GoalStatus), default=GoalStatus.ACTIVE)
    progress: Mapped[int] = mapped_column(Integer, default=0, comment="0-100")
    note: Mapped[str | None] = mapped_column(Text)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class StudyPlan(Base):
    """学习计划（主题/周期/目标/阶段），可挂在长期目标下"""

    __tablename__ = "study_plans"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    goal_id: Mapped[int | None] = mapped_column(ForeignKey("growth_goals.id"), default=None, comment="关联长期目标")
    title: Mapped[str] = mapped_column(String(200))
    objective: Mapped[str | None] = mapped_column(Text, comment="计划目标描述")
    stage: Mapped[str | None] = mapped_column(String(100), comment="当前阶段/周期描述")
    start_date: Mapped[date] = mapped_column(Date)
    end_date: Mapped[date | None] = mapped_column(Date, default=None)
    status: Mapped[PlanStatus] = mapped_column(SAEnum(PlanStatus), default=PlanStatus.ACTIVE)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class PlanTask(Base):
    """计划内任务"""

    __tablename__ = "plan_tasks"

    id: Mapped[int] = mapped_column(primary_key=True)
    plan_id: Mapped[int] = mapped_column(ForeignKey("study_plans.id"), index=True)
    stage_id: Mapped[int | None] = mapped_column(ForeignKey("plan_stages.id"), default=None, index=True, comment="所属阶段(可空=通用任务)")
    title: Mapped[str] = mapped_column(String(200))
    description: Mapped[str | None] = mapped_column(Text)
    due_date: Mapped[date | None] = mapped_column(Date, default=None)
    priority: Mapped[TaskPriority] = mapped_column(SAEnum(TaskPriority), default=TaskPriority.MEDIUM)
    status: Mapped[TaskStatus] = mapped_column(SAEnum(TaskStatus), default=TaskStatus.TODO)
    order_index: Mapped[int] = mapped_column(Integer, default=0)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    # ---- 番茄Todo式任务：预估时长 / 番茄数 / 标签 ----
    estimated_minutes: Mapped[int] = mapped_column(Integer, default=0)
    estimated_pomodoros: Mapped[int] = mapped_column(Integer, default=0)
    tags: Mapped[str | None] = mapped_column(String(200), default=None)
    # ---- 外部平台与验证 ----
    kind: Mapped[str] = mapped_column(String(20), default=TaskKind.STUDY.value, index=True)
    platform_id: Mapped[int | None] = mapped_column(Integer, default=None, index=True)
    #: minutes / count / score / times
    metric: Mapped[str] = mapped_column(String(20), default=TaskMetric.MINUTES.value)
    #: 达到该值自动完成任务；为空则只展示进度、手动勾选
    target_value: Mapped[int | None] = mapped_column(Integer, default=None)


class PlanTaskRecord(Base):
    """计划任务的非分钟进度：题数、得分、次数、自测/游戏结果。

    分钟不进这张表：分钟统一由 StudySession.task_id 汇总，避免与周报双计。
    """

    __tablename__ = "plan_task_records"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    task_id: Mapped[int] = mapped_column(ForeignKey("plan_tasks.id"), index=True)
    platform_id: Mapped[int | None] = mapped_column(Integer, default=None, index=True)
    kind: Mapped[str] = mapped_column(String(20), default=TaskKind.STUDY.value)
    metric: Mapped[str] = mapped_column(String(20), default=TaskMetric.COUNT.value)
    value: Mapped[int] = mapped_column(Integer, default=0)
    passed: Mapped[bool] = mapped_column(Boolean, default=False)
    note: Mapped[str | None] = mapped_column(String(300), default=None)
    study_date: Mapped[date] = mapped_column(Date, index=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class PlanStage(Base):
    """计划内阶段（任务流关卡）：AI 拆解或手动创建，提交成果后由 AI 评估打分"""

    __tablename__ = "plan_stages"

    id: Mapped[int] = mapped_column(primary_key=True)
    plan_id: Mapped[int] = mapped_column(ForeignKey("study_plans.id"), index=True)
    title: Mapped[str] = mapped_column(String(200), comment="阶段/关卡标题")
    goal: Mapped[str | None] = mapped_column(Text, comment="阶段目标/里程碑说明")
    order_index: Mapped[int] = mapped_column(Integer, default=0)
    status: Mapped[StageStatus] = mapped_column(SAEnum(StageStatus), default=StageStatus.LOCKED)
    ai_generated: Mapped[bool] = mapped_column(Boolean, default=False, comment="是否 AI 自动拆解")
    score: Mapped[int | None] = mapped_column(Integer, default=None, comment="AI 评估评分 0-100")
    evaluation: Mapped[str | None] = mapped_column(Text, comment="AI 综合评估")
    weaknesses: Mapped[str | None] = mapped_column(Text, comment="AI 指出的不足")
    suggestions: Mapped[str | None] = mapped_column(Text, comment="AI 对后续任务的改进建议")
    submitted_result: Mapped[str | None] = mapped_column(Text, comment="用户提交的阶段成果")
    submitted_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class PlanCheckin(Base):
    """任务打卡记录（完成时记录时长）"""

    __tablename__ = "plan_checkins"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    plan_id: Mapped[int] = mapped_column(ForeignKey("study_plans.id"), index=True)
    task_id: Mapped[int | None] = mapped_column(ForeignKey("plan_tasks.id"), default=None)
    check_date: Mapped[date] = mapped_column(Date, index=True)
    minutes: Mapped[int] = mapped_column(Integer, default=0, comment="投入时长(分钟)")
    note: Mapped[str | None] = mapped_column(String(300))
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    #: manual=手动 / task_done=任务完成自动 / pomodoro=番茄钟 / import=导入
    source: Mapped[str] = mapped_column(String(20), default="manual")
    study_session_id: Mapped[int | None] = mapped_column(Integer, default=None)


class DailyPresence(Base):
    """每日上线出勤：打开系统即算打卡，0 分钟，不计入计划/周报的学习统计。

    与 PlanCheckin 分开存：删计划会级联清掉任务打卡，但「今天来过」这件事
    不该被计划删除影响；连续打卡由 plan_streak 合并两张表的日期。
    """

    __tablename__ = "daily_presences"
    __table_args__ = (
        UniqueConstraint("student_id", "check_date", name="uq_daily_presence_student_date"),
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    check_date: Mapped[date] = mapped_column(Date, index=True)
    source: Mapped[str] = mapped_column(String(20), default="login", comment="login / app")
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))