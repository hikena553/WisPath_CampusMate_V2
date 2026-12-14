"""多 Agent 配置与运行记录。

- AgentDefinition：主控 / 学习规划 / 资源推荐 / 专业发展 / 成长反馈 五个 Agent；
- AgentPromptVersion：提示词版本，支持管理端回滚；
- AgentRun：每次子 Agent 执行的输入/输出/耗时，供 AI 调用记录页查询。
"""
from datetime import datetime, timezone

from sqlalchemy import Boolean, DateTime, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class AgentDefinition(Base):
    __tablename__ = "agent_definitions"

    id: Mapped[int] = mapped_column(primary_key=True)
    code: Mapped[str] = mapped_column(String(30), unique=True, index=True)
    name: Mapped[str] = mapped_column(String(50))
    description: Mapped[str | None] = mapped_column(String(200), default=None)
    system_prompt: Mapped[str] = mapped_column(Text, default="")
    # 允许使用的工具名 JSON 数组；空数组=继承学生端全部工具
    tools_json: Mapped[str | None] = mapped_column(Text, default=None)
    knowledge_categories: Mapped[str | None] = mapped_column(String(300), default=None)
    # 主控分派关键词：逗号/顿号分隔；空=回退内置 ROUTE_RULES
    trigger_keywords: Mapped[str | None] = mapped_column(String(500), default=None)
    model: Mapped[str | None] = mapped_column(String(100), default=None)
    temperature: Mapped[float] = mapped_column(default=0.5)
    max_tokens: Mapped[int] = mapped_column(Integer, default=2600)
    is_router: Mapped[bool] = mapped_column(Boolean, default=False)
    enabled: Mapped[bool] = mapped_column(Boolean, default=True, index=True)
    sort_order: Mapped[int] = mapped_column(Integer, default=0)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc),
        onupdate=lambda: datetime.now(timezone.utc),
    )


class AgentPromptVersion(Base):
    __tablename__ = "agent_prompt_versions"

    id: Mapped[int] = mapped_column(primary_key=True)
    agent_code: Mapped[str] = mapped_column(String(30), index=True)
    version: Mapped[int] = mapped_column(Integer, default=1)
    system_prompt: Mapped[str] = mapped_column(Text)
    created_by: Mapped[int | None] = mapped_column(Integer, default=None)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class AgentRun(Base):
    __tablename__ = "agent_runs"

    id: Mapped[int] = mapped_column(primary_key=True)
    conversation_id: Mapped[int | None] = mapped_column(Integer, index=True, default=None)
    message_id: Mapped[int | None] = mapped_column(Integer, index=True, default=None)
    user_id: Mapped[int] = mapped_column(Integer, index=True)
    agent_code: Mapped[str] = mapped_column(String(30), index=True)
    input_text: Mapped[str | None] = mapped_column(Text, default=None)
    output_text: Mapped[str | None] = mapped_column(Text, default=None)
    success: Mapped[bool] = mapped_column(Boolean, default=True)
    duration_ms: Mapped[int] = mapped_column(Integer, default=0)
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc), index=True
    )