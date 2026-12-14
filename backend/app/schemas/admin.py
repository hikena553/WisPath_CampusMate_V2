from pydantic import BaseModel, ConfigDict
from datetime import datetime


class KnowledgeItemCreate(BaseModel):
    category: str
    question: str
    answer: str
    tags: str | None = None


class KnowledgeItemUpdate(BaseModel):
    category: str | None = None
    question: str | None = None
    answer: str | None = None
    tags: str | None = None


class KnowledgeItemOut(BaseModel):
    id: int
    category: str
    question: str
    answer: str
    tags: str | None = None

    model_config = ConfigDict(from_attributes=True)


class DocumentOut(BaseModel):
    id: int
    filename: str
    file_type: str
    status: str
    chunk_count: int
    embedded_count: int = 0
    source_type: str = "file"      # file=上传文件 / url=网络数据源
    source_url: str | None = None  # 网络数据源地址
    created_at: str | None = None

    model_config = ConfigDict(from_attributes=True)


class KnowledgeUrlSourceCreate(BaseModel):
    """新增网络数据源（把外部数据位置引进知识库）"""

    url: str
    title: str | None = None


class ExternalSourceStats(BaseModel):
    total: int = 0
    file_count: int = 0
    url_count: int = 0


class TeacherCreate(BaseModel):
    username: str
    name: str
    college: str | None = None
    title: str | None = None
    department: str | None = None
    gender: str | None = None
    phone: str | None = None


class TeacherOut(BaseModel):
    id: int
    username: str
    name: str
    college: str | None = None
    avatar: str | None = None
    title: str | None = None
    department: str | None = None
    student_count: int = 0

    model_config = ConfigDict(from_attributes=True)


class TeacherCreatedOut(TeacherOut):
    """创建教师响应：仅此场景一次性返回初始密码（首登强制改密）。"""

    initial_password: str


class StudentBriefOut(BaseModel):
    id: int
    username: str
    name: str
    college: str | None = None
    department: str | None = None
    major_id: int | None = None
    grade: str | None = None
    education: str | None = None
    class_name: str | None = None
    class_group_id: int | None = None
    avatar: str | None = None
    score: float = 0
    crisis_level: str | None = None
    is_active: bool = True
    last_active_at: datetime | None = None

    model_config = ConfigDict(from_attributes=True)


class StudentUpdate(BaseModel):
    college: str | None = None
    department: str | None = None
    major_id: int | None = None
    grade: str | None = None
    education: str | None = None
    class_name: str | None = None
    class_group_id: int | None = None
    avatar: str | None = None
    gender: str | None = None
    age: int | None = None
    phone: str | None = None
    hometown: str | None = None
    tutor_id: int | None = None


class ImportResult(BaseModel):
    total: int
    created: int
    skipped: int
    errors: list[str] = []
