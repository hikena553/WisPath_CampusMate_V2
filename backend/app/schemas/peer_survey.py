"""匿名问卷互评的请求 / 响应模型。"""
from pydantic import BaseModel, Field


class SurveyQuestion(BaseModel):
    key: str
    label: str
    max: int = 5


class PeerSurveyCreate(BaseModel):
    title: str = Field(min_length=1, max_length=200)
    # 评价对象只能是学生
    target_type: str = "student"
    # college=分院学生群体，student=具体学生
    target_scope: str = Field(default="college")
    # 分院 id 或学生 user id
    target_id: int = Field(gt=0)
    period: str | None = None
    scale_hint: str | None = Field(default=None, max_length=200)
    questions: list[SurveyQuestion] = []
    status: str = "draft"


class PeerSurveyStatusUpdate(BaseModel):
    status: str


class PeerSurveyUpdate(BaseModel):
    """编辑问卷：已有答卷时只允许改标题/周期/评分说明。"""

    title: str | None = Field(default=None, min_length=1, max_length=200)
    target_type: str | None = "student"
    target_scope: str | None = None
    target_id: int | None = Field(default=None, gt=0)
    period: str | None = None
    scale_hint: str | None = Field(default=None, max_length=200)
    questions: list[SurveyQuestion] | None = None


class PeerSurveyAIDraftIn(BaseModel):
    """AI 辅助发起：用一句场景描述推荐问卷标题与评价维度。"""

    scene: str = Field(default="", max_length=200)
    target_type: str = "peer"


class PeerSurveyAIDraftOut(BaseModel):
    title: str
    questions: list[SurveyQuestion] = []
    # ai=大模型生成；rule=未配置模型时的本地规则兜底（前端如实标注）
    source: str = "ai"


class PeerSurveyOut(BaseModel):
    id: int
    title: str
    target_type: str
    target_scope: str | None = None
    target_id: int | None = None
    target_name: str | None = None
    period: str | None = None
    scale_hint: str | None = None
    questions: list[SurveyQuestion] = []
    status: str
    created_by: int
    created_at: str
    response_count: int = 0
    my_submitted: bool = False


class PeerSurveySubmit(BaseModel):
    # 兼容旧客户端；新问卷以问卷自身的目标为准，后端忽略该字段
    target_teacher_id: int | None = None
    scores: dict[str, int] = {}
    suggestion: str | None = None


class QuestionStat(BaseModel):
    key: str
    label: str
    max: int = 5
    average: float | None = None
    distribution: dict[str, int] = {}
    response_count: int = 0


class PeerSurveyResult(BaseModel):
    """聚合结果：任何单条答卷都不出接口。"""

    survey_id: int
    title: str
    target_teacher_id: int | None = None
    target_scope: str | None = None
    target_name: str | None = None
    scale_hint: str | None = None
    response_count: int = 0
    min_sample: int = 5
    enough_sample: bool = False
    overall_average: float | None = None
    questions: list[QuestionStat] = []
    suggestions: list[str] = []


class PeerSurveyMineItem(PeerSurveyResult):
    """我的被评结果（含问卷元信息）。"""

    period: str | None = None
    target_type: str = "peer"