from datetime import date, datetime

from pydantic import BaseModel, Field


class StudySessionCreate(BaseModel):
    mode: str = "focus"
    task_title: str | None = None
    planned_minutes: int = 25
    actual_minutes: int = 0
    completed: bool = True
    started_at: datetime | None = None
    ended_at: datetime | None = None
    study_date: date | None = None
    plan_id: int | None = None
    task_id: int | None = None
    tag: str | None = None
    source: str = "timer"
    platform_id: int | None = None
    strict: bool = False
    interrupted: bool = False
    client_session_id: str | None = None


class StudySessionOut(BaseModel):
    id: int
    mode: str
    task_title: str | None = None
    planned_minutes: int
    actual_minutes: int
    completed: bool
    study_date: date
    start_time: str | None = None
    end_time: str | None = None
    created_at: datetime | None = None
    plan_id: int | None = None
    task_id: int | None = None
    tag: str | None = None
    source: str = "timer"
    platform_id: int | None = None
    strict: bool = False
    interrupted: bool = False


class StudyDayOut(BaseModel):
    date: date
    focus_minutes: int = 0
    session_count: int = 0


class StudyTodayOut(BaseModel):
    date: date
    focus_minutes: int = 0
    session_count: int = 0


class StudyWeekOut(BaseModel):
    focus_minutes: int = 0
    session_count: int = 0
    completed_count: int = 0
    external_minutes: int = 0


class StudyOverviewOut(BaseModel):
    today: StudyTodayOut
    week: StudyWeekOut = Field(default_factory=StudyWeekOut)
    days: list[StudyDayOut]
    sessions: list[StudySessionOut]
