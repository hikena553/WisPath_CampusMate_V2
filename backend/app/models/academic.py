from datetime import datetime, date, time
from sqlalchemy import String, Float, Integer, Date, Time, ForeignKey, UniqueConstraint, Index
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.database import Base


class College(Base):
    """学院"""
    __tablename__ = "colleges"

    id: Mapped[int] = mapped_column(primary_key=True)
    name: Mapped[str] = mapped_column(String(50), unique=True)
    code: Mapped[str] = mapped_column(String(20), unique=True, comment="学院代码，如 SE")
    description: Mapped[str | None] = mapped_column(String(200))
    created_at: Mapped[datetime] = mapped_column(default=datetime.now)

    majors = relationship("Major", back_populates="college", cascade="all, delete-orphan")


class Major(Base):
    """专业"""
    __tablename__ = "majors"
    __table_args__ = (UniqueConstraint("college_id", "code"),)

    id: Mapped[int] = mapped_column(primary_key=True)
    college_id: Mapped[int] = mapped_column(ForeignKey("colleges.id"), index=True)
    name: Mapped[str] = mapped_column(String(100))
    code: Mapped[str] = mapped_column(String(20), comment="专业代码")
    description: Mapped[str | None] = mapped_column(String(200))
    created_at: Mapped[datetime] = mapped_column(default=datetime.now)

    college = relationship("College", back_populates="majors")
    class_groups = relationship("ClassGroup", back_populates="major", cascade="all, delete-orphan")


class ClassGroup(Base):
    """班级"""
    __tablename__ = "class_groups"
    __table_args__ = (UniqueConstraint("major_id", "grade", "name"),)

    id: Mapped[int] = mapped_column(primary_key=True)
    major_id: Mapped[int] = mapped_column(ForeignKey("majors.id"), index=True)
    name: Mapped[str] = mapped_column(String(100), comment="班级名称，如 2024级软件工程1班")
    grade: Mapped[int] = mapped_column(Integer, comment="入学年份")
    student_count: Mapped[int | None] = mapped_column(Integer)
    created_at: Mapped[datetime] = mapped_column(default=datetime.now)

    major = relationship("Major", back_populates="class_groups")
    courses = relationship("Course", back_populates="class_group", cascade="all, delete-orphan")
    students = relationship("User", back_populates="class_group")


class Course(Base):
    """课程 - 按班级维度

    授课教师有两种表达，必须同时保留：

    - ``teacher_id``：结构化外键，指向 ``users.id``。**新数据一律写这个**，
      只有它能回答「这位老师教哪些课」，也是教师端「我的教学」全部查询的入口。
    - ``teacher``：历史沿用的姓名字符串。教务导入的原始数据只有姓名，
      一次性回填无法保证 100% 命中（同名、离职、教师账号尚未创建），
      所以保留它作为读取兜底，并供管理端在回填核对清单里修正。

    过渡期查询约定（见 ``app/api/academic.py::_teacher_course_filter``）：
    ``teacher_id == me`` 或 ``(teacher_id IS NULL AND teacher == 我的姓名)``。
    一旦回填覆盖率达标，可下线后半个条件。
    """
    __tablename__ = "courses"
    __table_args__ = (
        Index("ix_courses_class_semester", "class_group_id", "semester"),
        Index("ix_courses_teacher_semester", "teacher_id", "semester"),
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    class_group_id: Mapped[int] = mapped_column(ForeignKey("class_groups.id"), index=True)
    name: Mapped[str] = mapped_column(String(100))
    # 结构化授课教师（可空：允许先建课再指派，也兼容历史未回填数据）
    teacher_id: Mapped[int | None] = mapped_column(
        ForeignKey("users.id"), index=True, default=None, comment="授课教师用户 id"
    )
    teacher: Mapped[str] = mapped_column(String(50), comment="授课教师姓名（历史字段，读取兜底）")
    location: Mapped[str] = mapped_column(String(100))
    day_of_week: Mapped[int] = mapped_column(Integer, comment="星期几 1-7")
    start_period: Mapped[int] = mapped_column(Integer)
    end_period: Mapped[int] = mapped_column(Integer)
    week_start: Mapped[int] = mapped_column(Integer)
    week_end: Mapped[int] = mapped_column(Integer)
    # 单次调课：「某周的课被挪到别的时间」时，把被挪走的那一周记在这里，
    # 读课表时该周不再显示这条课（补课另建一条 week_start==week_end==目标周 的记录）。
    # 逗号分隔，如 "5,7"；为空表示整段学期正常上课。
    skip_weeks: Mapped[str | None] = mapped_column(
        String(100), default=None, comment="跳过的教学周，逗号分隔，如 5,7"
    )
    # 这条课是由哪张调课申请补出来的（增课为 None），便于溯源与撤销
    source_change_id: Mapped[int | None] = mapped_column(Integer, default=None, index=True)
    semester: Mapped[str] = mapped_column(String(20), comment="学期，如 2024-2025-1")
    credit: Mapped[float | None] = mapped_column(Float)
    created_at: Mapped[datetime] = mapped_column(default=datetime.now)
    updated_at: Mapped[datetime] = mapped_column(default=datetime.now, onupdate=datetime.now)

    class_group = relationship("ClassGroup", back_populates="courses")
    teacher_user = relationship("User", foreign_keys=[teacher_id])


class Semester(Base):
    """学期配置（手工管理，无课程数据时也能在课程表中展示）"""
    __tablename__ = "semesters"

    id: Mapped[int] = mapped_column(primary_key=True)
    value: Mapped[str] = mapped_column(String(20), unique=True, comment="学期值，如 2025-2026-2")
    label: Mapped[str] = mapped_column(String(50), comment="显示名称，如 2025-2026 第二学期")
    created_at: Mapped[datetime] = mapped_column(default=datetime.now)


class Grade(Base):
    __tablename__ = "grades"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    course_name: Mapped[str] = mapped_column(String(100))
    score: Mapped[float] = mapped_column(Float)
    credit: Mapped[float] = mapped_column(Float)
    gpa: Mapped[float] = mapped_column(Float)
    semester: Mapped[str] = mapped_column(String(20))


class StudentSemesterGoal(Base):
    """学生按学期设定的目标绩点（原先只存浏览器 localStorage）。"""

    __tablename__ = "student_semester_goals"
    __table_args__ = (
        UniqueConstraint("student_id", "semester", name="uq_student_semester_goal"),
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    semester: Mapped[str] = mapped_column(String(20))
    target_gpa: Mapped[float] = mapped_column(Float)
    created_at: Mapped[datetime] = mapped_column(default=datetime.now)
    updated_at: Mapped[datetime] = mapped_column(
        default=datetime.now, onupdate=datetime.now
    )


class Exam(Base):
    __tablename__ = "exams"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    course_name: Mapped[str] = mapped_column(String(100))
    exam_date: Mapped[date] = mapped_column(Date)
    start_time: Mapped[time] = mapped_column(Time)
    end_time: Mapped[time] = mapped_column(Time)
    location: Mapped[str] = mapped_column(String(100))
