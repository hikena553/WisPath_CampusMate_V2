from pydantic import BaseModel, ConfigDict
from datetime import datetime
from typing import Optional


class AnnouncementOut(BaseModel):
    id: int
    teacher_id: int
    teacher_name: str = ""
    title: str
    content: str
    urgency: str
    attachment_url: Optional[str] = None
    # 发布范围：class_group_id 为空 = 名下全体学生
    class_group_id: Optional[int] = None
    # 冗余的班级名，前端直接用，省一次字典查询
    class_name: str = ""
    # published=已发布 / withdrawn=已撤回
    status: str = "published"
    # 阅读统计：已读人数 / 应读人数 / 触达率（0~100）
    read_count: int = 0
    target_count: int = 0
    read_rate: int = 0
    is_read: bool = False
    created_at: datetime

    model_config = ConfigDict(from_attributes=True)


class AnnouncementPageOut(BaseModel):
    items: list[AnnouncementOut]
    total: int
    page: int
    page_size: int
    counts: dict[str, int]


class AnnouncementCreate(BaseModel):
    title: str
    content: str
    urgency: str = "normal"
    class_group_id: Optional[int] = None


class TeacherClassOption(BaseModel):
    """教师可选的可发布班级（来自其名下学生实际所属班级）。"""

    id: int
    name: str
    student_count: int = 0


class UnreadCountOut(BaseModel):
    count: int


class AnnouncementReachItem(BaseModel):
    """单条公告的触达回执：应读人数、已读数与触达率（percent 0~100）。"""

    announcement_id: int
    title: str
    urgency: str = "normal"
    total: int = 0
    read: int = 0
    rate: int = 0


class AnnouncementReachOut(BaseModel):
    items: list[AnnouncementReachItem] = []
    total: int = 0
    read: int = 0
    rate: int = 0


class ScheduleOut(BaseModel):
    id: int
    date: str
    content: str
    urgency: str = "normal"
    completed: bool = False
    completed_at: Optional[datetime] = None

    model_config = ConfigDict(from_attributes=True)


class ScheduleCreate(BaseModel):
    date: str
    content: str
    urgency: str = "normal"


class ScheduleUpdate(BaseModel):
    completed: bool
