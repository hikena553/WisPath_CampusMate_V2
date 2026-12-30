import json

from pydantic import BaseModel, ConfigDict, field_validator
from datetime import datetime


class CommunityCircleCreate(BaseModel):
    name: str
    description: str | None = None
    category: str = "学习"


class CommunityCircleOut(BaseModel):
    id: int
    name: str
    description: str | None = None
    category: str
    owner_id: int
    owner_name: str = ""
    member_count: int = 0
    joined: bool = False
    is_owner: bool = False
    # 是否由资讯账号（role=MEDIA）生成，用于管理端区分学生自建圈子
    is_media: bool = False
    created_at: datetime | None = None


class CommunityPostCreate(BaseModel):
    category: str = "分享"
    title: str
    content: str
    # 文字封面：作者自定义封面展示的那句话；为空时前端取正文首段
    cover_text: str | None = None
    # 圈子帖子：为空表示发到全校广场
    circle_id: int | None = None
    # 配图：传 URL 数组，落库存 JSON 字符串（与作品集 images 同一套写法）
    images: list[str] | None = None


class CommunityPostUpdate(BaseModel):
    category: str | None = None
    title: str | None = None
    content: str | None = None
    cover_text: str | None = None
    images: list[str] | None = None
    circle_id: int | None = None


class CommunityPostOut(BaseModel):
    id: int
    student_id: int
    category: str
    title: str
    content: str
    cover_text: str | None = None
    view_count: int = 0
    like_count: int = 0
    comment_count: int = 0
    created_at: datetime | None = None
    author_name: str | None = None
    author_avatar: str | None = None
    author_is_following: bool = False
    liked: bool = False
    images: list[str] = []
    # 服务端统一算好的封面：列表卡片与详情左栏同源，避免正文被截断后两边取图不一致
    cover_image: str | None = None
    # 预生成摘要：入库时预热并落库，列表/详情直接读，避免点进详情才抓原文
    summary: str | None = None
    summary_ai: bool = False
    circle_id: int | None = None
    circle_name: str | None = None

    model_config = ConfigDict(from_attributes=True)

    @field_validator("images", mode="before")
    @classmethod
    def _parse_images(cls, v):
        """库里 images 是 JSON 字符串，出参统一成数组（前端只认数组）。"""
        if not v:
            return []
        if isinstance(v, str):
            try:
                parsed = json.loads(v)
                return [str(x) for x in parsed if x] if isinstance(parsed, list) else []
            except (ValueError, TypeError):
                return []
        return v


class CommunitySourceLink(BaseModel):
    """帖子正文里带出的原文地址（汇总帖一条帖子可能有多条）。"""

    title: str = ""
    url: str


class CommunityPostSummaryOut(BaseModel):
    """详情页摘要：正文自带的摘要优先，没有则由 LLM/本地抽取生成。"""

    summary: str | None = None
    ai_generated: bool = False
    source_links: list[CommunitySourceLink] = []
    source_url: str | None = None
    # 原文封面图：帖子本身没有图时用它补卡片/详情左栏
    cover_image: str | None = None


class CommunityTranslateIn(BaseModel):
    text: str


class CommunityTranslateOut(BaseModel):
    translation: str
    provider: str = ""


class CommunityTranslateBatchIn(BaseModel):
    """整页英文化：一次提交当前页面的所有待翻译文案。"""

    texts: list[str]


class CommunityTranslateBatchOut(BaseModel):
    translations: list[str]
    provider: str = ""


class CommunityCommentCreate(BaseModel):
    content: str


class CommunityCommentOut(BaseModel):
    id: int
    post_id: int
    student_id: int
    content: str
    created_at: datetime | None = None
    author_name: str | None = None
    author_avatar: str | None = None

    model_config = ConfigDict(from_attributes=True)


class LikeOut(BaseModel):
    liked: bool
    count: int