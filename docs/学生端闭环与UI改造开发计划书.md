# 学生端全量闭环与 UI 重做开发计划书（最终完整版）

> 版本：v3.0 · 2026-12-08
> 执行方式：P0 地基优先；每阶段独立验收。
> 默认决策：导师含管理端；社群做贴吧式圈子；核心 6 页先线框+高保真；审批可配置多级但默认单级；短信全部保持预留桩；不做真人点对点通话。

## 0. 五项要求落实对照

| 要求 | 计划书落实位置 | 最终交付 |
|---|---|---|
| 1. 14 个半闭环收尾，短信保持预留桩 | §4 + WP2-WP10 | 每项有入口、处理、状态、通知/回看、验收 |
| 2. 未闭环/仅展示/下线全部处理；表情语音换开源最优 | §3、§5、WP1/WP9/WP12 | 删除清单 + 闭环清单 + 模型替换与 A/B |
| 3. 7 个关键断点完整修复 | §6 + WP3/WP8/WP10 | 代码、迁移、测试、E2E |
| 4. 学生端网页 UI 全面重做 | §7 + WP11 | 设计令牌、组件库、逐页线框/高保真、全页面改造 |
| 5. 图中六大功能补齐并打通 | §8 + WP11 | 六模块现状→补充→数据/API/UI/链路/验收 |

## 1. 现状与目标

**已闭环 10 条**：AI 对话、危机处置、请假、调课、工单、课表接入、知识库 RAG、简历导出、材料归档、公告已读。

**半闭环 14 条**：主动触达、教师任务、关怀中心、家长共享、同伴互评、学生求助、学习规划、成长档案、消息群聊、失物社区、外部资讯、认证、统一审批、成绩考试。

**未闭环/仅展示/下线**：Agent 定时任务（代码已删）、真人语音通话房（不存在）、学生通知假数据、销假、多级审批、强制改密、问卷学生入口、关怀事项状态、成绩导入、考试数据、资源发布、校园资讯审核、小绵管家持续会话。

**目标**：先修地基与 7 断点，再收尾 14 个半闭环，然后按混合风重做学生端 UI；所有新闭环必须有状态、通知、回看和测试。

## 2. 技术原则与边界

1. 复用 `notification_service`、`realtime_hub`、`learning_event_service.emit`、`badge_service.evaluate_and_award`、`teacher_task_service`、`approval_service`、`guardian_service`、`social_service.push_forum_message`。
2. 先状态后页面；迁移只走 Alembic（接 head `z4b5c6d7e8f9`）；迁移前备份副本演练。
3. 旧路由全部 redirect，保留 2 个版本；孤儿页在 UI 迁移完成后删除。
4. UI 只换壳不重写内核：`ChatPanel` 的 SSE/语音、`MessagesPage` 的 WS/分页、`PlanView` 的业务状态保留。
5. 模型全部保留旧版 A/B 回退。
6. 不做：真实短信、真人通话、教师/管理端整体换肤、支付。

## 3. 数据与架构改动

### 3.1 新增表

| 表 | 关键字段 | 用途 |
|---|---|---|
| `crisis_interventions` | alert_id、teacher_id、type、note、follow_up_date | 危机干预历史 |
| `agent_tool_calls` | conversation_id、tool_name、args/result 摘要、success、duration_ms | AI 工具审计 |
| `message_citations` | message_id、source_type、source_id、title、score、url | RAG 引用来源 |
| `revoked_tokens` | fingerprint、expires_at | 令牌吊销持久化 |
| `approval_flows` / `approval_flow_nodes` / `approval_instances` / `approval_steps` | 业务类型、节点顺序、审批人、或签/会签、动作、意见 | 通用多级审批引擎 |
| `study_resources` | title、category、type、course_id、description、file_url、link_url、status | 专业课程/学习资料/时政 |
| `proactive_actions` | student_id、rule_code、title、status、notification_id、acted_at | 主动触达状态机 |
| `community_circles` / `community_circle_members` | 圈子名、简介、圈主、成员/角色 | 贴吧式圈子 |
| `mentor_scenes` / `mentor_prompt_versions` | 场景、提示词、知识分类、工具、版本、启用 | AI 导师管理端配置 |

### 3.2 修改表

`care_events` 加 `status/done_at`；`praise_records` 加 `acknowledged_at`；`community_posts` 加 `circle_id/review_status/shared_from_type/shared_from_id`；`community_comments` 加 `review_status`；`lost_found_items` 加 `review_status`；`external_feed_items` 加 `review_status`；`campus_impression_items` 加 `review_status`；`messages` 加 `read_at`；`conversation_messages` 加 `citations_json`；`emotion_records` 加 `session_id`；`growth_goals` 增加可见性字段。

### 3.3 不新增表

- 成长规划：`User + ClassGroup + Grade + LearningEvent + GrowthGoal` 聚合 `GET /api/growth/plan-overview`。
- 成绩/考试：复用 `Grade`/`Exam`。
- 计划动态调整：复用 `PlanTask/PlanStage/LearningEvent`，调整记录写 `LearningEvent(verb="plan.rebalanced")`。

## 4. 十四个半闭环逐项收尾

| # | 功能 | 收尾方案 | 验收 |
|---|---|---|---|
| 1 | 主动触达 | `proactive_actions` 状态；`send_notification` + SSE；学生通知页已读/忽略/已处理；48h 去重 | 3 秒内红点；忽略后不重复 |
| 2 | 教师任务 | “智能生成”入口；接入已联系/记录关怀/办结/重开；危机 `crisis_open`、请假 `leave_frequent` 统一钩子；到期提醒 | 5 个状态可走完；危机闭环任务自动办结 |
| 3 | 关怀中心 | `CareEvent.status/done_at`；家访完成通知学生并同步家长台账；激励加学生确认；服务端结算徽章 | 事项可完成/恢复；学生可确认 |
| 4 | 家长共享 | 请假通过自动 `scene=leave` 台账；家长首次查看通知教师；短信桩只记真实状态 | 台账状态真实；教师收到查看通知 |
| 5 | 同伴互评 | 新增 `/student/surveys`；开放/关闭/提交通知；匿名约束不变 | 学生可填；教师收到通知 |
| 6 | 学生求助 | 恢复学生入口；提交通知辅导员、回复通知学生；`mental` 类进入危机研判 | 两端通知可达 |
| 7 | 学习规划 | 任务/打卡/阶段提交写 `LearningEvent`；每日提醒周期任务；周报；服务端勋章；AI 动态调整 | 不打开页面也收到提醒；周报可见 |
| 8 | 成长档案 | `PUT /growth/records/{id}`；评分与标签统一 `derive_growth_tags`；技能编辑迁回；证书纳入评分；成长规划聚合 | 记录可编辑；雷达与标签同源 |
| 9 | 消息/群聊 | 单聊 `message_read` + `read_at`；群聊 `read_count`；离线写 `Notification(type=MESSAGE)`；社区互动 `push_forum_message` | 已读可见；离线有通知 |
| 10 | 失物/社区 | 状态变更通知双方；`review_status` + 管理员审核；举报/屏蔽；互动通知 | 未审不公开；认领/关闭有通知 |
| 11 | 外部资讯 | 学生只读；源管理仅管理员；抓取默认 pending；AI 引用 approved 资讯；校园资讯加审核 | 学生不能改源；AI 能引用 |
| 12 | 认证 | 生产禁止仅图形验证码；管理员重置保留；强制改密；`revoked_tokens`；账号中心/安全页 | 未改密被拦；旧 token 失效 |
| 13 | 统一审批 | 通用审批引擎（默认单级，可配多级/会签）；前端统一 `reviewApproval`；按 kind 生成链接；工单共享队列；补频繁请假钩子；补销假 | 四类走同一入口；通知跳转正确 |
| 14 | 成绩/考试 | 成绩 Excel 导入（学号/课程/学分/绩点/学期 upsert）；考试 CRUD/导入；管理端入口；GPA 统一学分加权；空态 | 导入→校验→落库→分析→展示全通 |

## 5. 未闭环/仅展示/已下线处理

| 项 | 处理 |
|---|---|
| Agent 定时任务 | 删除 README `:108,:332`、数据字典 `agent_cron_tasks`、数据库规范过期注释；历史迁移保留不断链 |
| 真人语音通话房 | 删除 README `:59,:350` 错误描述；保留 AI 语音对话；不新增 WebRTC/TURN/通话表 |
| 学生通知假数据 | 删除 `systemNotice.ts`；`MessagesPage`/搜索页改 `/api/notifications` |
| 销假 | 启用已有 `return_confirmed/return_confirmed_at`，新增销假接口与状态 |
| 多级/会签审批 | 通用审批引擎，默认单级，管理端可配节点/或签/会签 |
| 强制改密 | 中间件 + 路由守卫；保留提醒横幅 |
| 问卷学生入口 | `/student/surveys` |
| 关怀事项状态 | `CareEvent.status/done_at` |
| 成绩导入/考试数据 | 管理端 Excel 导入 + 考试 CRUD/导入 |
| 资源中心发布 | `study_resources` 管理端上传/审核，学生分类/收藏 |
| 校园资讯审核 | `campus_impression_items.review_status` |
| 小绵管家 | 合并到 AI 成长导师：资讯简报 + RAG 问答，不再单独维护半成品 |
| 孤儿页 | `GradePage/GradeAnalysisPage/ServicePage/MyRequestsPage/GrowthPage` 先迁出技能编辑/求助/工单撤销，UI 完成后删除 |
| 教师端演示假数据 | 删除 `StudentsPage.vue` 演示点赞/评论/收藏 |
| 过期 README | 修正周报、成绩批量导入、强制改密、`/api/workflows`、通话房等描述 |

## 6. 七个关键断点修复

| # | 修复 | 关键改动 | 测试 |
|---|---|---|---|
| 1 | 危机硬词入口 | 先 `detect_extreme_keywords`，命中直接 `triage`；普通词再走 LLM | 硬词单独出现必产生预警 |
| 2 | 轻度预警通知 | 轻度通知导师（important，24h 去重）；中/重度即时 SSE；启用 `auto_notify_counselor` 配置 | 轻度不刷屏但可见；开关生效 |
| 3 | 危机闭环 | `crisis_interventions` 历史；`resolved=false` 不写 `resolved_at`；闭环推 SSE；要求至少一条干预 | 时间戳/历史/多端同步正确 |
| 4 | 危机→任务 | 中/重度建 `crisis_open` 任务；闭环自动办结；重开重建；任务完成不反向关闭危机；修 `source_id` 冲突 | 双向状态一致，无冲突 |
| 5 | 学生通知 | `student-notification` SSE 域；学生通知页 + 铃铛 + 未读；主动触达状态 | 双端 3 秒同步 |
| 6 | AI 工具/引用 | `agent_tool_calls` 审计；`message_citations` 保留 document/question/score；前端来源卡片；工具失败可见 | 可复盘调用；回答有来源 |
| 7 | 学业闭环 | 成绩 Excel 导入；考试 CRUD/导入；管理端入口；GPA 学分加权统一；空态 | 导入→分析全通 |

## 7. UI 重做

**方向**：DeepSeek 式极简壳 + 豆包式柔和卡片 + 番茄钟式数据/任务卡。

**设计令牌**（`frontend/src/styles/student-ui.css`）：
- 背景 `#F7F8FA`、卡片 `#FFF`、墨色 `#111318`、次级 `#6B7280`、主色 `#4D6BFE`、紫 `#7C5CFF`、成功 `#16A34A`、警告 `#D97706`、危险 `#DC2626`。
- 字体系统无衬线；标题 28/22/17，正文 14/13；圆角 12/16/20/999；阴影 0 1px 2px / 0 8px 24px；动效 160-240ms。
- 映射 Element Plus：`--el-color-primary`、`--el-border-radius-*`、`--el-font-family`、`--el-text-color-*`。

**布局**：
- 桌面：左侧 232px 可折叠导航 + 顶部 56px + 内容最大 1280px。
- 移动：底部 5 tab（今天/学业/AI导师/成长/社区）+ 安全区；消息/通知走顶部图标。
- 顶部：搜索、通知铃铛、头像；头像菜单含我的/账号安全/退出。

**基础组件**：`StuCard`、`StuSectionHeader`、`StuListRow`、`StuChip`、`StuButton`、`StuStat`、`StuEmpty`、`StuSkeleton`、`StuPageHeader`、`StuTabs`、`StuRadarChart`、`StuHeatmap`、`StuTaskItem`、`StuPostCard`、`StuShareSheet`、`MentorSceneGrid`。

**逐页交付**（核心 6 页先线框 + 高保真评审，通过后开发）：
1. 今天；2. 成长；3. AI 导师；4. 学习计划；5. 学习资源；6. 社区。
其余页面按设计系统改造：登录/注册/找回/改密、学业、消息/通知、我的/账号安全/文件/反馈/关怀/问卷。

**响应式/质量**：390×844、768、1280 三档；暗色模式统一变量；对比度/热区/键盘；`prefers-reduced-motion` 降级；删除孤儿页与旧蓝色顶栏/EP 默认蓝。

## 8. 图中六大功能

| 模块 | 已有 | 补充 | 打通链路 |
|---|---|---|---|
| 注册登录管理 | 登录/注册/找回/改密/QQ/短信后端 | 账号中心、安全页、强制改密、登录设备、退出全部设备、生产注册校验、管理员重置 | 登录→Today；改密→全端失效；绑定→账号安全 |
| 成长档案管理（成长规划） | 成长记录/项目/证书/雷达/作品集/材料/勋章/`GrowthGoal` | 成长规划聚合：基本信息、学习情况、发展目标、AI 画像摘要；记录编辑；评分同源；可见性控制 | 记录/成绩/计划/目标→画像→AI 导师→简历/作品集 |
| 学习资源管理 | ResourcesPage、收藏、知识库、外部资讯 | `study_resources` 三分类 + `course_id` 关联；管理端上传/审核/分类；详情/搜索/收藏/AI 推荐 | 资源→收藏→AI 导师引用→计划任务 |
| AI 成长导师 | SSE 对话、工具、RAG、会话项目 | 场景入口；画像注入；RAG 来源；生成计划/推荐资源；管理端场景/提示词/知识分类/模型/统计 | 画像/成绩/计划/资源→导师→计划/资源/成长记录 |
| 学习计划管理 | 计划/阶段/任务/打卡/连击/AI 阶段评估 | 学习事件、每日提醒、周报、AI 动态调整、打卡分享、服务端勋章 | 计划→打卡/事件→画像/周报→导师调整 |
| 动态分享管理 | 社区帖子/评论/点赞、失物、资讯 | 贴吧式圈子：创建/加入/关注、圈内发帖、圈主管理、打卡话题；审核/举报/互动通知 | 打卡/成长→分享→圈子互动→通知作者 |

**成长规划数据基础**：`User` + `Grade/LearningEvent/PlanCheckin/StudySession` + `GrowthGoal` + `derive_growth_tags/calc_radar_score`；新增 `GET /api/growth/plan-overview` 聚合，不重复建表。

**AI 导师 Agent 编排**：画像分析 → 规划生成 → RAG 检索 → 工具执行 → 结果评审/引用校验；`/api/agent/chat` 增加 `scene`，回答落 `citations`，前端来源卡片，可一键生成计划/收藏资源。

**学习计划动态调整**：`/plan/insights` + 近 7 天完成率 → `POST /plan/plans/{id}/rebalance` 生成建议 → 学生确认 → 改任务日期/优先级/阶段 → 写 `LearningEvent`；不静默改计划。

## 9. 表情与语音模型

- **检测**：YOLOv8n（AGPL 风险）→ OpenCV YuNet 320（MIT，约 0.23MB），5 关键点对齐，保留旧模型 A/B。
- **表情**：80px rafmix4 → HSEmotion/EmoNeXt EfficientNet-B0 8 类 ONNX（224×224 RGB，ImageNet 归一化）；新增 `contempt`，前后端标签/统计同步；可配置 7 类映射回退。
- **ASR**：SenseVoice 默认 + faster-whisper large-v3-turbo 可选；本地 Python 3.10 sidecar，HTTP 调用；云端 Qwen 兜底。
- **TTS**：CosyVoice 2 开源主引擎（独立服务）+ Edge/Qwen 兜底；统一 16kHz PCM；无 GPU 用 Kokoro/MeloTTS 降级。
- **情绪去重**：前端 batch 与后端 WS 关闭二选一，统一 `session_id`。
- **不做真人通话**；README 改为“AI 语音对话”。

## 10. 里程碑与 P0

| 阶段 | 内容 | 周期 |
|---|---|---|
| **P0** | 计划书落盘；死代码/假数据清理；通知底座+学生通知页；危机 1-5；危机→任务；成绩/考试导入；主动触达状态 | 2-3 周 |
| **P1** | AI 审计/引用；审批引擎；任务/关怀/家长/互评/求助；统一审批+销假 | 4 周 |
| **P2** | 设计令牌/组件库；核心 6 页线框+高保真；新壳/Today/认证/成长/计划 | 5 周 |
| **P3** | AI 导师学生端+管理端；学习资源；社群圈子/打卡分享；消息/失物/资讯/认证收尾 | 4 周 |
| **P4** | 3.10 sidecar；YuNet/HSEmotion；CosyVoice/Whisper；A/B/性能 | 3 周 |
| **P5** | 全量回归、迁移演练、文档、发布 | 2 周 |

合计约 20-22 周；两人并行可压缩到 12-14 周。

**P0 立即执行**：
1. 新建 `docs/学生端闭环与UI改造开发计划书.md`，落盘本计划。
2. 清理 cron 文档残留、短信假成功、写死通知、教师演示假数据、过期 README。
3. 通知底座：`notification_service` SSE + `student-notification` 域 + 学生通知页 + 铃铛红点。
4. 危机修复：硬词入口、轻度通知、`crisis_interventions`、闭环推送、时间戳修正、`auto_notify_counselor`。
5. 危机→教师任务双向联动；任务页“智能生成”和中间状态。
6. 成绩 Excel 导入 + 考试 CRUD/导入 + 管理端入口 + 前端空态。
7. 主动触达 `proactive_actions` 状态 + 学生端已读/忽略。
8. 测试：`test_crisis_flow`、`test_proactive`、`test_teacher_task_flow`、`test_grade_import`、SSE 通知用例；`npm run build`；浏览器 E2E。

## 11. 验收标准

**功能**：14 个半闭环逐项“入口→处理→状态→回看/通知”，无假数据；7 个断点全部有回归测试；六大功能导航可达；旧路由 redirect；孤儿页删除；教师端 CampusPage 兼容。

**UI**：核心 6 页线框+高保真评审通过后再开发；390/768/1280 截图回归；新组件库覆盖 90%；无旧蓝色/EP 默认蓝残留；暗色一致或隐藏入口。

**模型**：YuNet+HSEmotion 端到端准确率 ≥ 当前基线 0.8313，或给出差距与回退；ASR/TTS sidecar `/health` 正常；16kHz 无变调；情绪不重复；许可合规。

**工程**：`pytest` 定向用例全绿；`python -c "import app.main"`；`npm run build` 零报错；Alembic 副本升级成功；迁移前备份；README/数据字典与代码一致。

## 12. 风险与回退

| 风险 | 处理 |
|---|---|
| 范围大/周期长 | P0 独立交付；每阶段验收；不做 P2P/真实短信 |
| 巨石页拆分回归 | 保留旧路由/`?tab=`；先抽逻辑再换壳；截图基线 |
| 教师端 CampusPage 破坏 | 保留 `role`/插槽；单独回归 |
| 模型许可/精度 | YuNet MIT 优先；HSEmotion A/B 不达标保留 rafmix4；CosyVoice 无 GPU 用轻量 TTS |
| 3.13/3.10 混用 | 主后端 3.13；ASR/TTS 独立 3.10 sidecar；不再塞 cp310 包 |
| 迁移破坏数据 | 备份 + 副本演练 + 新字段默认值兼容 |

## 13. 执行进度（2026-12-09）

### P0 已完成

- 完成 P0：通知底座、学生通知中心、危机 1-5 断点、危机→任务联动、成绩/考试导入、主动触达状态、死代码/假数据清理。
- 迁移：`d1e2f3a4b5c6`（危机干预）、`e2f3a4b5c6d7`（主动触达）。
- 验证：P0/P1 定向测试 48 passed；前端 `npm run build` 通过。

### P1 已完成

- **AI 审计/引用**：`agent_tool_calls`、`message_citations`；工具调用逐次审计；RAG 来源随回复落库并在前端展示来源卡片。
- **通用审批引擎**：`approval_flows/nodes/instances/steps`；默认单级，可配置多级/或签/会签；已接入请假、工单、材料、调课；新增管理员流程配置 API。
- **销假**：审批通过后可确认返校，写 `return_confirmed/at` 并通知导师。
- **关怀/求助/互评/家长**：关怀事项完成状态、家访完成通知、激励确认；求助提交/回复通知；问卷开放/提交通知 + 学生问卷页；请假审批自动生成家长台账、家长首次查看通知教师；短信仍为预留桩。
- **学习规划**：任务完成/打卡/阶段提交写 `LearningEvent`；打卡/任务完成服务端结算勋章；新增 `/api/plan/weekly-report`。
- 迁移：`f3a4b5c6d7e8`（AI 审计）、`b5c6d7e8f9a0`（关怀/激励）、`c6d7e8f9a0b1`（审批引擎）。

### P1 补充完成

- 计划提醒的后台周期任务已上线（每小时检查、按天去重）。
- 周报前端“本周学习”卡片已上线。
- 审批流程管理端页面 `/admin/approval-flows` 已上线：四类业务可配置多级节点、或签/会签、启用状态。
- 剩余：AI 实际回答验证受当前 LLM API Key 401 影响，需替换有效 Key 后再做端到端引用验证。

### P2 已完成（第一阶段）

- 新增学生端设计令牌 `frontend/src/styles/student-ui.css`（颜色/字阶/圆角/阴影/EP 主题映射）。
- 新增基础组件：`StuCard/StuPageHeader/StuSectionHeader/StuButton/StuStat/StuChip/StuEmpty/StuSkeleton`。
- 学生端壳层换肤：白底顶栏、黑色胶囊选中态、桌面导航改为今天/学业/成长/社区/AI 导师/消息；移动底部 5 项 + 消息/通知固定入口。
- 新增新“今天”首页 `/student/today`（仅网页端入口）：课程、待办任务勾选、AI 提醒、成长速览、快捷入口、校园公告。
- `/student` 恢复为原 AI 首页，移动端保持原 5 个底部导航；AI 导师别名 `/student/ai`，`/student/agent` 保留 redirect。
- 新增设计规范与核心六页线框文档：`docs/学生端UI设计规范与核心页线框.md`。

### P2 第二阶段已完成

- 成长独立页 `/student/growth`（网页端）：基本信息、成长值、五维能力、记录/目标/技能/项目；移动端仍自动回到学业中心成长 tab。
- 学习计划独立页 `/student/plan`（网页端）：直接复用 PlanView；移动端仍自动回到学业中心计划 tab。
- 桌面导航新增“资源”入口 `/student/resources`。
- 网页端个人中心新版：头像/基本信息、成长值、勋章墙、简历、成长速览、快捷入口、编辑资料与账号安全；移动端继续使用原个人中心。
- 网页端学习资源页：为你推荐 / 知识库检索 / 时政资讯 / 我的收藏；移动端继续使用原资源空间。
- AI 导师网页端场景入口：学习规划 / 专业学习 / 就业升学 / 竞赛论文（移动端不显示）。
- 今天页/成长页新增“分享到社区”：学习打卡与成长感悟可直接发帖。
- 网页端贴吧式学习圈子：创建/加入/退出圈子、圈内发帖、分区筛选、点赞；移动端仍使用原交流社区。
- 新增 `community_circles` / `community_circle_members`，帖子支持 `circle_id` 归属。
- 修复 SSE 长连接持有数据库 Session 导致的连接池耗尽问题（认证后立即归还连接）。

### P3 已完成（第一批）

- 学习资源闭环：新增 `study_resources` 表与迁移；管理端 `/admin/resources` 可新增/编辑/删除专业课程、学习资料、时政信息；学生网页资源页新增“课程资料”分类与收藏。
- 管理员可维护资源，学生端按分类浏览，移动端仍使用原资源空间。
- AI 导师管理端：新增 `mentor_scenes` / `mentor_prompt_versions`；管理端 `/admin/mentor` 可新增/编辑/删除场景、配置提示词与知识分类、启停与排序；提示词变更自动生成版本；学生网页端场景入口从配置读取，接口失败回退内置场景。
- 周报闭环：今天页“本周学习”卡片展示打卡/分钟/活跃天与 7 日柱状图；计划到期/任务逾期改为后台每小时检查并按天去重推送，不再依赖打开计划页。

### P3 已完成（第二批：网页端内容与视觉收口）

- 网页端导航收敛为「今天 / 学业 / 成长 / 校园资讯」，AI 导师独立强调按钮。
- 学习资源与交流社区并入校园资讯 `/student/news`，共用「推荐 / 学习资源 / 交流社区 / 通知公告 / 教学动态」内容流；旧 `/student/resources`、`/student/circles` 自动落到对应页签。
- 校园资讯网页端改为浅色内容工作台：白色焦点主稿 + 速览 + 单列信息流；分类为黑色胶囊，支持有图主稿优先与图片失败回退。
- 消息页统一到 1280px 圆角内容面；学业中心内容轴统一为 1280px，侧栏改为黑色胶囊；学习计划独立页改为深色主视觉 + 左右两栏。
- 注册页补齐网页端白卡布局，与登录页同一套桌面尺寸；移动端样式不变。
- 修复全部 `.stu-page` 在 flex 容器中被收缩到内容宽度（约 505px）的问题，统一为 1280px 内容轴。
- 网页端全局壳层改为顶部导航 + 学业下拉菜单；学业中心子页由顶栏“学业”下拉驱动，移动端底部导航不变。
- 学习计划页去掉蓝色渐变头，改为 4 项紧凑统计 + 任务/计划双栏 + 关卡条，1280×800 一屏完成。
- 成绩分析改为“成绩概览 / 学期明细 / 目标计划”三分区，默认只显示概览；课程画像默认折叠。
- 课程表增加今日/本周/学时/教学周统计，并按本周最后一节课裁掉空行。
- 自习室、今日报告、作品集完成桌面端重排：自习室两栏计时/记录，今日报告双栏紧凑排版并补齐加载态，作品集恢复顶栏、增加概览卡与项目网格。

### P4 已开始

- 本地 SenseVoice ASR 已在主服务内落地：`backend/models/sense-voice`，不可用时回退云端 qwen-audio-asr。
- 浏览器端人脸检测 + 表情识别已有本地 ONNX 链路（YOLOv8n 检测 + rafmix4 表情模型），并带 YOLO/face-api 回退。
- 情绪记录去重已完成：前端挂断不再批量上报，WebSocket 关闭为唯一落库入口，并只记录情绪变化点，避免同一表情重复计数。
- 独立语音 sidecar 已落地：`backend/sidecar/voice_sidecar.py` 提供 `/health`、`/asr`、`/tts`；
  主服务配置 `VOICE_SIDECAR_URL` 后优先调用，未配置/失败时回退 SenseVoice/Edge TTS。
  sidecar 在 Python 3.10 独立运行，模型目录和启动方式见 `backend/sidecar/README.md`。
- 剩余：模型权重部署与实测（CosyVoice）、YuNet/HSEmotion A/B、核心 6 页逐页截图回归。

### 尚待完成

- P4 剩余项：部署 CosyVoice 模型并实测 16k 音频链路、YuNet/HSEmotion 替换与 A/B。
- 核心 6 页已完成 1280/768 宽度与横向溢出回归，报告见 `docs/学生端UI回归报告.md`；
  仍需管理员/学生真实账号做逐页视觉与交互验收。