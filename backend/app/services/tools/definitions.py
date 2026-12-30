"""AI 工具定义（学生端 + 教师端）——纯数据列表，供 LLM function calling 使用。

p4_2 拆分自 tool_registry.py，与其他模块零依赖。
"""




TOOL_DEFINITIONS = [
    {
        "type": "function",
        "function": {
            "name": "create_leave",
            "description": "创建请假申请。当学生表达请假意图时（如'请假'、'想请假'、'参加比赛需要请假'等），提取信息并自动创建请假申请",
            "parameters": {
                "type": "object",
                "properties": {
                    "start_date": {"type": "string", "description": "请假开始日期，格式YYYY-MM-DD"},
                    "end_date": {"type": "string", "description": "请假结束日期，格式YYYY-MM-DD"},
                    "reason": {"type": "string", "description": "请假原因"},
                    "leave_type": {"type": "string", "enum": ["competition", "sick", "personal", "other"], "description": "请假类型"}
                },
                "required": ["start_date", "end_date", "reason", "leave_type"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "create_growth_record",
            "description": "提取成长记录信息（不保存）。当学生提到获得了荣誉、竞赛获奖、取得奖项、参与实践、发表论文、取得成果，或上传了证明材料时，调用此工具提取信息，然后将提取结果展示给学生确认",
            "parameters": {
                "type": "object",
                "properties": {
                    "title": {"type": "string", "description": "记录标题"},
                    "record_type": {"type": "string", "enum": ["honor", "competition", "practice", "paper", "achievement"], "description": "类型：honor荣誉/competition竞赛/practice实践/paper论文/achievement成果"},
                    "description": {"type": "string", "description": "详细描述，从材料中提取关键信息，不要编造"},
                    "date": {"type": "string", "description": "发生日期，格式YYYY-MM-DD，从材料中提取，提取不到则留空"},
                    "honor_level": {"type": "string", "description": "荣誉等级：校级/省级/国家级/国际级"},
                    "organizer": {"type": "string", "description": "竞赛主办方"},
                    "competition_level": {"type": "string", "description": "竞赛等级：校级/省级/国家级/国际级"},
                    "practice_type": {"type": "string", "description": "实践类型：社会志愿活动/三下乡/支教/西部计划/筑梦扬帆计划/其他社会实践"},
                    "paper_type": {"type": "string", "description": "期刊类型：普刊/核心期刊/SCI/EI/顶刊/会议论文"},
                    "paper_name": {"type": "string", "description": "论文题目"},
                    "first_author": {"type": "string", "description": "第一作者"},
                    "achievement_type": {"type": "string", "description": "成果类型：发明专利/实用新型专利/软件著作权等"},
                    "achievement_name": {"type": "string", "description": "成果名称"},
                    "attachment_url": {"type": "string", "description": "证明材料URL，如果有上传文件则填写"}
                },
                "required": ["title", "record_type"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "confirm_growth_record",
            "description": "确认并保存成长记录。学生确认信息无误后调用此工具，将成长记录正式保存到数据库",
            "parameters": {
                "type": "object",
                "properties": {
                    "title": {"type": "string", "description": "记录标题"},
                    "record_type": {"type": "string", "enum": ["honor", "competition", "practice", "paper", "achievement"], "description": "类型"},
                    "description": {"type": "string", "description": "详细描述"},
                    "date": {"type": "string", "description": "发生日期，格式YYYY-MM-DD"},
                    "honor_level": {"type": "string", "description": "荣誉等级"},
                    "organizer": {"type": "string", "description": "竞赛主办方"},
                    "competition_level": {"type": "string", "description": "竞赛等级"},
                    "practice_type": {"type": "string", "description": "实践类型"},
                    "paper_type": {"type": "string", "description": "期刊类型"},
                    "paper_name": {"type": "string", "description": "论文题目"},
                    "first_author": {"type": "string", "description": "第一作者"},
                    "achievement_type": {"type": "string", "description": "成果类型"},
                    "achievement_name": {"type": "string", "description": "成果名称"},
                    "attachment_url": {"type": "string", "description": "证明材料URL"}
                },
                "required": ["title", "record_type"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "update_project_stage",
            "description": "更新项目对话的当前阶段进度。当项目对话中用户完成了当前阶段目标时，调用此工具推进到下一阶段",
            "parameters": {
                "type": "object",
                "properties": {
                    "stage": {"type": "string", "description": "新的阶段名称，如'方案设计'、'实施优化'"}
                },
                "required": ["stage"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "submit_service_request",
            "description": "提交办事服务申请（在校证明、调宿申请等）",
            "parameters": {
                "type": "object",
                "properties": {
                    "title": {"type": "string", "description": "申请标题"},
                    "content": {"type": "string", "description": "申请内容详情"},
                    "request_type": {"type": "string", "enum": ["certificate", "other"], "description": "申请类型"}
                },
                "required": ["title", "content", "request_type"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_schedule",
            "description": "查询学生的课程表信息",
            "parameters": {
                "type": "object",
                "properties": {
                    "date": {"type": "string", "description": "查询日期，格式YYYY-MM-DD，不传则查本周"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_grades",
            "description": "查询学生的成绩和GPA信息",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_exams",
            "description": "查询学生的考试安排",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_knowledge",
            "description": "查询校园知识库（办事流程、规章制度、校园导航等）",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": {"type": "string", "description": "查询关键词"}
                },
                "required": ["query"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_sceneries",
            "description": "查询校园风景信息",
            "parameters": {
                "type": "object",
                "properties": {
                    "area": {"type": "string", "enum": ["anzhou", "youxian"], "description": "校区：anzhou安州/youxian游仙，不传则查全部"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_announcements",
            "description": "查询教务处官网最新通知公告（实时抓取）",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "analyze_grades",
            "description": "查询学生成绩数据用于学情分析，包括各科成绩、GPA、学分等。调用后根据返回数据进行分析",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "analyze_schedule",
            "description": "查询学生课程表数据用于学习规划分析。调用后根据返回的课表数据给出建议",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "analyze_growth",
            "description": "查询学生成长档案数据用于综合能力评估。调用后根据返回的成长记录给出建议",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "search_lost_found",
            "description": "检索失物招领处是否已有某个物品的记录。当学生说'我丢了XX'、'有没有人捡到XX'、'帮我查下失物招领'时必须先调用此工具查询，再决定是否登记。keyword 请填物品通用名（如'保温杯'），不要带'我的''黑色'等修饰词",
            "parameters": {
                "type": "object",
                "properties": {
                    "keyword": {"type": "string", "description": "物品关键词，多个词用空格分隔，如'保温杯'或'钱包 校园卡'"},
                    "item_type": {"type": "string", "enum": ["lost", "found", "all"], "description": "检索范围：found=别人捡到待领的（找自己丢的东西优先用这个），lost=他人的寻物启事，all=全部。默认 all"},
                    "limit": {"type": "integer", "description": "返回条数，默认5"}
                },
                "required": ["keyword"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "create_lost_found",
            "description": "在失物招领处发布寻物启事或招领信息。仅当 search_lost_found 确认没有匹配记录后调用，用于直接帮学生登记",
            "parameters": {
                "type": "object",
                "properties": {
                    "type": {"type": "string", "enum": ["lost", "found"], "description": "lost=学生丢了东西（发寻物启事），found=学生捡到东西（发招领信息）"},
                    "title": {"type": "string", "description": "物品名称，简短含关键特征，如'黑色保温杯'"},
                    "description": {"type": "string", "description": "物品特征（颜色/品牌/外观/内含物），取自用户描述或图片识别结果，不要编造"},
                    "location": {"type": "string", "description": "丢失或拾到的地点，如'博雅楼3楼自习室'，未知则留空"},
                    "contact": {"type": "string", "description": "联系方式，留空则默认使用当前用户的手机号/学号"},
                    "image_url": {"type": "string", "description": "物品图片URL，用户上传了图片时必须填写"}
                },
                "required": ["type", "title"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_plan_overview",
            "description": "查询学生的学习计划概览：长期目标、进行中的计划与进度、今日待办任务、打卡连续天数。当学生问'我的学习计划''今日任务''计划进度''打卡多少天'时调用",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_study_room",
            "description": "查询自习室专注计时记录：今日专注总时长、专注次数、近几天每日专注时长与最近学习内容。当学生问'今天学了多久''专注记录了多久''自习时长''最近计时了哪些任务'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "days": {"type": "integer", "description": "查询最近多少天的每日汇总，默认 7，最大 30"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_plan_stages",
            "description": "查询学习计划的闯关关卡（阶段任务流）：各关卡状态、任务完成进度、AI 评分与评估意见。当学生问'计划的关卡''阶段任务''闯关进度''第几关'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "plan_id": {"type": "integer", "description": "学习计划ID，不传则查询所有进行中计划的关卡"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "submit_plan_stage",
            "description": "提交学习计划某关卡的阶段成果，AI 将评估打分（0-100）、综合评估、指出不足并给出后续调整建议。当学生说'提交第X关成果''完成这关了''上传阶段成果'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "stage_id": {"type": "integer", "description": "关卡（阶段）ID"},
                    "result": {"type": "string", "description": "阶段成果说明：完成了哪些任务、产出了什么、数据与收获"}
                },
                "required": ["stage_id", "result"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_portfolio",
            "description": "查询学生的作品集：项目经历、证书荣誉、简历情况。当学生问'我的作品集''有哪些项目''证书情况''简历'时调用",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_community_posts",
            "description": "查询交流社区的帖子：支持按分类筛选、关键词搜索、按热度排序。当学生问'社区里有什么''大家都在聊什么''某某话题的帖子'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "q": {"type": "string", "description": "搜索关键词，不传则查全部"},
                    "category": {"type": "string", "enum": ["技术", "提问", "分享", "求助"], "description": "帖子分类，不传则查全部"},
                    "sort": {"type": "string", "enum": ["latest", "hot"], "description": "排序：latest最新/hot最热，默认 latest"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "create_community_post",
            "description": "在交流社区发布帖子。当学生表达了分享/提问/求助的内容并希望发到社区时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "title": {"type": "string", "description": "帖子标题"},
                    "content": {"type": "string", "description": "帖子正文内容"},
                    "category": {"type": "string", "enum": ["技术", "提问", "分享", "求助"], "description": "帖子分类，默认分享"}
                },
                "required": ["title", "content"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_resources",
            "description": "查询资源中心：学习资源（知识库）、校园信息、行业资讯以及我的收藏。当学生问'有什么学习资源''帮我找资料''我的收藏''就业信息'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "q": {"type": "string", "description": "搜索关键词，不传则查全部"},
                    "category": {"type": "string", "enum": ["all", "learning", "industry", "campus"], "description": "资源分类：all全部/learning学习资源/industry行业资讯/campus校园信息，默认 all"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_profile_overview",
            "description": "查询学生的个人成长画像：技能、兴趣、长期目标、成长记录数、近期打卡情况。当学生问'我的画像''我的技能兴趣''成长目标'时调用",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "create_help_request",
            "description": "向辅导员发起求助。当学生表达遇到困难、需要老师帮助（学业困扰/生活困难/心理情绪/人际关系等）时调用，直接把求助提交给辅导员，辅导员会一对一回复。可匿名提交",
            "parameters": {
                "type": "object",
                "properties": {
                    "category": {"type": "string", "enum": ["academic", "life", "mental", "relation", "other"], "description": "求助类型：academic学业困扰/life生活困难/mental心理情绪/relation人际关系/other其他，默认other"},
                    "content": {"type": "string", "description": "求助内容：学生遇到的困难与希望获得的帮助，取自学生描述，不要编造"},
                    "anonymous": {"type": "boolean", "description": "是否匿名提交（老师看不到姓名），默认false"}
                },
                "required": ["content"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_my_help_requests",
            "description": "查询学生自己发起过的求助及辅导员的回复进度。当学生问'我的求助''老师回复了吗''求助进度'时调用",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    # ============ 就业投递（求职中心）：平台 / 招考公告 / 我的投递 ============
    {
        "type": "function",
        "function": {
            "name": "query_job_platforms",
            "description": "查询学生端可用的就业平台（BOSS直聘、国聘、前程无忧、国家学生就业服务平台、兼职外包平台等），返回分类、入口链接与搜索模板。当学生问'有哪些就业平台''去哪里投简历''招考/兼职平台有哪些'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "category": {"type": "string", "enum": ["all", "comprehensive", "soe", "campus", "gig"], "description": "平台分类：comprehensive综合招聘/soe央国企/campus就业服务/gig兼职外包，默认all"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "recommend_job_notices",
            "description": "查询已审核发布的招考公告（央企/国企/事业编/公务员等）与公开兼职接单信息。当学生问'最近有什么招考公告''适合我的事业编/国企公告''有什么兼职可以接'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "notice_type": {"type": "string", "enum": ["all", "career", "gig"], "description": "all全部 / career招考公告 / gig兼职接单，默认all"},
                    "keyword": {"type": "string", "description": "关键词（岗位、单位、地区等），可选"},
                    "limit": {"type": "integer", "description": "返回条数，默认10，最大20"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_my_applications",
            "description": "查询学生自己的投递记录与统计（总数、已投递、回复率、各状态数量）。当学生问'我的投递''我投了哪些''投递进度怎么样''有几个面试'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "status": {"type": "string", "enum": ["todo", "applied", "viewed", "interview", "offer", "rejected", "archived"], "description": "按状态筛选，可选"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "create_job_application",
            "description": "在指定就业平台创建一条投递任务（记录岗位、企业、城市、所用简历），返回平台入口链接；学生确认要投递/投简历时调用。需要学生明确岗位名称与平台",
            "parameters": {
                "type": "object",
                "properties": {
                    "platform_name": {"type": "string", "description": "平台名称（支持模糊，如 BOSS直聘、国聘、前程无忧）"},
                    "platform_id": {"type": "integer", "description": "平台 ID（可先调用 query_job_platforms 获取），与 platform_name 二选一"},
                    "job_title": {"type": "string", "description": "投递岗位名称"},
                    "company": {"type": "string", "description": "企业/单位名称，可选"},
                    "city": {"type": "string", "description": "工作城市，可选"},
                    "resume_filename": {"type": "string", "description": "使用的简历文件名，可选"},
                    "status": {"type": "string", "enum": ["todo", "applied"], "description": "初始状态：todo待投递（默认）/ applied已投递"},
                    "note": {"type": "string", "description": "备注，可选"}
                },
                "required": ["job_title"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "update_job_application_status",
            "description": "更新某条投递记录的状态（例如投递完成改为 applied、收到面试改为 interview、拿到 offer 改为 offer）。当学生说'我投完了''把那条改成已投递''收到面试通知了'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "application_id": {"type": "integer", "description": "投递记录 ID（可先调用 query_my_applications 获取）"},
                    "status": {"type": "string", "enum": ["todo", "applied", "viewed", "interview", "offer", "rejected", "archived"], "description": "新状态"},
                    "note": {"type": "string", "description": "更新备注，可选"}
                },
                "required": ["application_id", "status"]
            }
        }
    },
    # ============ 阶段五：简历工具 / 兼职 / 情绪 / 材料 / 反馈 / 接管 UI ============
    {
        "type": "function",
        "function": {
            "name": "match_jobs",
            "description": "按学生成长档案对岗位做匹配度评估（四维加权：技能/项目/学业/证书）。给了岗位参数就评估该岗位；什么都不给则在岗位库中挑出最匹配的 Top N 个岗位。当学生问'我适合什么岗位''我的简历和 Java 后端匹配吗''哪些岗位最适合我'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "job_key": {"type": "string", "description": "岗位 key（如 backend / frontend / algo / data / teacher / civil / soe / general 等），可先不填直接看推荐"},
                    "industry": {"type": "string", "description": "行业 key（如 internet / ai / finance / education / hardware / design / public / medical / other），可选"},
                    "custom_job": {"type": "string", "description": "岗位库里没有的自定义岗位名，可选"},
                    "top_n": {"type": "integer", "description": "未指定岗位时返回的推荐条数，默认 5，最大 10"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "generate_resume",
            "description": "基于学生成长档案（教育背景、项目、荣誉、证书、技能）生成简历草稿内容（不生成文件），返回目标岗位、匹配度、各板块内容与改进建议，供学生确认。当学生说'帮我写简历''生成一份简历''做一份针对后端开发的简历'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "job_key": {"type": "string", "description": "目标岗位 key，可先调用 match_jobs 获取"},
                    "industry": {"type": "string", "description": "目标行业 key，可选"},
                    "custom_job": {"type": "string", "description": "自定义岗位名，可选"},
                    "template_key": {"type": "string", "description": "简历模板 key，默认 classic"},
                    "objective": {"type": "string", "description": "自我评价（可选，不传则按档案自动生成）"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "export_resume",
            "description": "把简历导出为 Word(docx) 或 PDF 文件，保存到上传目录并登记进「我的简历」。当学生确认简历草稿、说'导出简历''下载 PDF 简历''生成 Word 简历'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "job_key": {"type": "string", "description": "目标岗位 key，可选"},
                    "industry": {"type": "string", "description": "目标行业 key，可选"},
                    "custom_job": {"type": "string", "description": "自定义岗位名，可选"},
                    "template_key": {"type": "string", "description": "简历模板 key，默认 classic"},
                    "fmt": {"type": "string", "enum": ["docx", "pdf"], "description": "导出格式：docx 或 pdf，默认 docx"},
                    "objective": {"type": "string", "description": "自我评价（可选）"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_gig_jobs",
            "description": "查询已审核的公开兼职 / 外包接单信息（猪八戒、码市、程序员客栈、牛客等来源）。当学生问'有什么兼职可以做''最近有哪些外包单''找点兼职'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "keyword": {"type": "string", "description": "关键词（如 前端、设计、文案），可选"},
                    "limit": {"type": "integer", "description": "返回条数，默认 10，最大 20"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "record_emotion",
            "description": "把学生此刻的情绪记入情绪树洞（台账）。当学生在聊天中明确表达情绪（如'我今天好难过''压力好大''有点焦虑'）且适合记录时调用；需要从学生的话里提取 emotion、可选 note 与 trigger_tag",
            "parameters": {
                "type": "object",
                "properties": {
                    "emotion": {"type": "string", "enum": ["happy", "surprised", "neutral", "sad", "fearful", "angry", "disgusted", "negative"], "description": "情绪标签：happy开心/surprised惊讶/neutral平静/sad难过/fearful害怕/angry生气/disgusted厌恶/negative低落"},
                    "note": {"type": "string", "description": "情绪摘要 / 学生原话（最多 200 字，已脱敏）"},
                    "trigger_tag": {"type": "string", "enum": ["study", "relation", "sleep", "family", "other"], "description": "触发事件：study学习压力/relation人际关系/sleep睡眠/family家庭/other其他，可选"},
                    "confidence": {"type": "number", "description": "置信度 0~1，默认 1"}
                },
                "required": ["emotion"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_emotion_habits",
            "description": "查询学生近 N 天的情绪节律与生活习性画像（情绪分布、逐日情绪曲线、触发事件、连续低落天数、打卡连击、专注时长、最近记录）。当学生问'我最近情绪怎么样''我的情绪节律''我为什么总是难过'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "days": {"type": "integer", "description": "统计天数 7~30，默认 14"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_materials",
            "description": "查询学生自己的材料档案（证件、证明、成绩单、学籍材料）及归档状态。当学生问'我的材料档案''证明材料提交了吗''我的证件归档了吗'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "category": {"type": "string", "enum": ["all", "identity", "statement", "grade", "register", "other"], "description": "材料分类，默认 all"},
                    "status": {"type": "string", "enum": ["pending", "approved", "rejected"], "description": "归档状态，可选"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "submit_feedback",
            "description": "代学生提交一条意见反馈（问题反馈 / 功能建议 / 投诉 / 其他），管理员会在后台看到并回复。仅当学生明确要求提交反馈 / 提意见 / 投诉时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "type": {"type": "string", "enum": ["bug", "feature", "complaint", "other"], "description": "反馈类型：bug问题反馈/feature功能建议/complaint投诉/other其他"},
                    "title": {"type": "string", "description": "反馈标题，不填则取内容前 30 字"},
                    "content": {"type": "string", "description": "反馈详细内容"},
                    "contact": {"type": "string", "description": "联系方式（手机号/邮箱），可选"}
                },
                "required": ["content"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "ui_navigate",
            "description": "接管界面：提议带学生跳转到指定页面（需学生在前端确认条点击允许后才执行）。当学生说'打开情绪树洞''去我的投递''带我去学习计划'时调用；target 必须是受支持的学生端路由",
            "parameters": {
                "type": "object",
                "properties": {
                    "target": {"type": "string", "enum": ["/student/today", "/student/ai", "/student/emotion", "/student/growth", "/student/plan", "/student/materials", "/student/feedback", "/student/profile"], "description": "目标路由：/student/growth 可配合 payload.tab=applications|career|gig|platforms|resume"},
                    "payload": {"type": "object", "description": "附加查询参数，如 {\"tab\": \"applications\"}"},
                    "reason": {"type": "string", "description": "为什么要打开这个页面（给学生的说明）"}
                },
                "required": ["target"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "ui_open_dialog",
            "description": "接管界面：提议打开学生端弹窗 / 抽屉（需学生确认后执行）。支持 resume-export（简历导出向导）、job-application（投递助手）、emotion-shredder（情绪回收站）。当学生说'打开投递助手''我要导出简历''帮我打开情绪回收站'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "target": {"type": "string", "enum": ["resume-export", "job-application", "emotion-shredder"], "description": "弹窗标识"},
                    "payload": {"type": "object", "description": "预置参数（如 job_title / platform_name / note），可选"},
                    "label": {"type": "string", "description": "确认条展示的动作名，可选"},
                    "reason": {"type": "string", "description": "为什么要打开（给学生的说明）"}
                },
                "required": ["target"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "ui_prefill_form",
            "description": "接管界面：提议打开表单并预填内容（需学生确认后执行，提交前仍由学生核对）。支持 job-application（投递助手：job_title/platform_name/company/city）与 ai-chat（AI 对话框：q）。当学生说'帮我填一条投递：Java开发 @ BOSS直聘''帮我问 AI 关于…'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "target": {"type": "string", "enum": ["job-application", "ai-chat"], "description": "目标表单"},
                    "payload": {"type": "object", "description": "要预填的字段，如 {\"job_title\": \"Java 后端开发\", \"platform_name\": \"BOSS直聘\"}"},
                    "label": {"type": "string", "description": "确认条展示的动作名，可选"},
                    "reason": {"type": "string", "description": "说明，可选"}
                },
                "required": ["target", "payload"]
            }
        }
    },
]


# ============ Teacher Tools ============

TEACHER_TOOL_DEFINITIONS = [
    {
        "type": "function",
        "function": {
            "name": "query_pending_leaves",
            "description": "查询名下学生待审批的请假申请。教师说'查看待批请假'、'有哪些请假'时调用",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_students",
            "description": "查询教师名下的学生列表及基本信息（成绩、成长记录数、危机等级等）",
            "parameters": {
                "type": "object",
                "properties": {
                    "search": {"type": "string", "description": "搜索关键词（姓名/学号/学院），不传则查全部"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_crisis_alerts",
            "description": "查询名下学生的心理危机预警列表。教师说'查看预警'、'有危机预警吗'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "resolved": {"type": "boolean", "description": "是否只看已处理的，不传则看全部"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "approve_leave",
            "description": "审批请假申请（通过或驳回）。教师说'批准请假'、'同意'、'驳回'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "leave_id": {"type": "integer", "description": "请假申请ID"},
                    "action": {"type": "string", "enum": ["approve", "reject"], "description": "approve通过/reject驳回"},
                    "reject_reason": {"type": "string", "description": "驳回原因（驳回时必填）"}
                },
                "required": ["leave_id", "action"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_student_detail",
            "description": "查看某个学生的详细信息（成长记录、项目、危机预警、请假记录等）",
            "parameters": {
                "type": "object",
                "properties": {
                    "student_name": {"type": "string", "description": "学生姓名"}
                },
                "required": ["student_name"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_growth_stats",
            "description": "查看名下学生的成长统计数据（各类型记录数量）",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_knowledge",
            "description": "查询校园知识库（办事流程、规章制度、校园导航等）",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": {"type": "string", "description": "查询关键词"}
                },
                "required": ["query"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_announcements",
            "description": "查询教务处官网最新通知公告（实时抓取）",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "analyze_leave",
            "description": "查询请假申请的详细信息用于审批分析，包括学生信息、请假原因、时间等。教师说'分析这个请假'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "leave_id": {"type": "integer", "description": "请假申请ID"}
                },
                "required": ["leave_id"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_teacher_tasks",
            "description": "查询教师自己的待办 / 跟进任务。教师说'我的待办'、'今天要跟进谁'、'有哪些逾期任务'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "status": {"type": "string", "enum": ["pending", "contacted", "cared", "done", "expired"], "description": "按状态筛选，不传则全部"},
                    "due": {"type": "string", "enum": ["today", "overdue"], "description": "today只看今天到期 / overdue只看逾期未完成"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "create_teacher_task",
            "description": "为教师创建一条跟进任务（可关联学生）。教师说'帮我记一下要联系某某'、'给他建个跟进'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "title": {"type": "string", "description": "任务标题"},
                    "detail": {"type": "string", "description": "任务说明 / 跟进要点"},
                    "student_name": {"type": "string", "description": "关联学生姓名（可选）"},
                    "due_at": {"type": "string", "description": "截止日期，格式 YYYY-MM-DD（可选）"}
                },
                "required": ["title"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "create_care_record",
            "description": "为名下学生记录一条侧写（关怀记录 / 谈心谈话 / 评语）。教师说'记录一下和某某的谈话'、'给他写条评语'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "student_name": {"type": "string", "description": "学生姓名"},
                    "content": {"type": "string", "description": "记录内容"},
                    "record_type": {"type": "string", "enum": ["care", "talk", "comment"], "description": "care关怀 / talk谈心谈话 / comment评语，默认care"},
                    "is_private": {"type": "boolean", "description": "是否仅教师可见，默认true"}
                },
                "required": ["student_name", "content"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_care_records",
            "description": "查看某个学生的侧写记录（关怀 / 谈心谈话 / 评语）。教师说'看看某某的记录'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "student_name": {"type": "string", "description": "学生姓名"}
                },
                "required": ["student_name"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_my_portfolio",
            "description": "查看自己的教师成长档案汇总（工作案例/荣誉/培训研修/研究成果）。教师说'我的成长档案'、'我有哪些成果'时调用",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "create_portfolio_item",
            "description": "为自己新增一条成长档案。教师说'记一条成长档案/工作案例/荣誉'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "title": {"type": "string", "description": "档案标题"},
                    "item_type": {"type": "string", "enum": ["case", "honor", "training", "research"], "description": "case工作案例/honor荣誉/training培训研修/research研究成果，默认case"},
                    "reflection": {"type": "string", "description": "反思（可选）"},
                    "occurred_on": {"type": "string", "description": "发生日期 YYYY-MM-DD（可选）"}
                },
                "required": ["title"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_my_survey_results",
            "description": "查看自己的匿名问卷被评结果（仅聚合，样本不足时不展示分布）。教师说'我的互评结果'、'问卷评分'时调用",
            "parameters": {"type": "object", "properties": {}}
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_care_calendar",
            "description": "查看人文关怀日历事项（生日/困难学生/学业预警等）。教师说'这个月要关怀谁'、'关怀日历'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "month": {"type": "string", "description": "月份 YYYY-MM，不传为当月"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_guardian_logs",
            "description": "查看某学生的家长联系人与家校沟通台账。教师说'某某的家长沟通记录'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "student_name": {"type": "string", "description": "学生姓名"}
                },
                "required": ["student_name"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_learning_events",
            "description": "查看某学生的学情事件底座数据（请假/关怀/成果等行为分布）。教师说'某某的学情数据'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "student_name": {"type": "string", "description": "学生姓名"},
                    "days": {"type": "integer", "description": "统计窗口天数，默认30"}
                },
                "required": ["student_name"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_student_insight",
            "description": "AI 学情诊断：给出可溯源的风险画像与辅导建议。教师说'帮我诊断一下某某'、'某某最近怎么样'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "student_name": {"type": "string", "description": "学生姓名"},
                    "days": {"type": "integer", "description": "统计窗口天数，默认30"}
                },
                "required": ["student_name"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_help_requests",
            "description": "查询名下学生提交的求助（含匿名）。教师说'有哪些学生求助'、'待受理求助'、'学生求助情况'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "status": {"type": "string", "enum": ["pending", "processing", "resolved"], "description": "按状态筛选：pending待受理/processing帮扶中/resolved已帮助，不传则全部"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "reply_help_request",
            "description": "受理并回复学生的求助，形成帮扶闭环。教师说'回复这个求助'、'帮他处理一下'、'告诉他……'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "request_id": {"type": "integer", "description": "求助ID"},
                    "reply": {"type": "string", "description": "给学生的回复与帮扶建议"},
                    "status": {"type": "string", "enum": ["processing", "resolved"], "description": "处理状态：processing帮扶中/resolved已帮助，默认resolved"}
                },
                "required": ["request_id", "reply"]
            }
        }
    },
    # ============ 教学域工具（PH3）：让绵小城能直接处理课表/考勤/作业/成绩 ============
    {
        "type": "function",
        "function": {
            "name": "query_my_courses",
            "description": "查询课表与任课教师。不传 teacher_name 时查「我教的课」；传 teacher_name 时查该任课教师的课表（可跨教师查询，用于排课协调/找同事）。教师说'我这周有什么课''我的课表''查一下张老师的课表''周三谁有课'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "teacher_name": {"type": "string", "description": "可选，任课教师姓名（支持模糊）。不传则查我自己的课"},
                    "weekday": {"type": "integer", "description": "可选，星期几：1=周一…7=周日"},
                    "semester": {"type": "string", "description": "可选，学期如 2025-2026-2，不传则用当前学期"}
                },
                "required": []
            }
        }
    },
    # ============ 日程 / 班级公告：补齐「我的计划」与公告发布的智能体闭环 ============
    {
        "type": "function",
        "function": {
            "name": "query_teacher_schedules",
            "description": "查询教师自己的日程安排/计划（按月份）。教师说'我的计划''这周/这个月有什么安排''查看日程'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "year": {"type": "integer", "description": "年份，如 2026，不传则当前年"},
                    "month": {"type": "integer", "description": "月份 1-12，不传则当前月"}
                },
                "required": []
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "create_teacher_schedule",
            "description": "新增一条教师日程/计划。教师说'帮我把XX加到日程''下周三提醒我做什么''安排一个计划'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "content": {"type": "string", "description": "日程内容"},
                    "date": {"type": "string", "description": "日期 YYYY-MM-DD，不传则今天"},
                    "urgency": {"type": "string", "enum": ["normal", "important", "urgent"], "description": "紧急程度，默认normal"}
                },
                "required": ["content"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "publish_class_announcement",
            "description": "给名下学生发布一条班级公告，并即时推送站内通知。教师说'写一条班级公告''发个通知给全班''通知学生XX'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "title": {"type": "string", "description": "公告标题"},
                    "content": {"type": "string", "description": "公告正文"},
                    "urgency": {"type": "string", "enum": ["normal", "important", "urgent"], "description": "紧急程度，默认normal"}
                },
                "required": ["title", "content"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "resolve_crisis_alert",
            "description": "处置名下的心理危机预警：标记已介入（关闭）或重新打开。教师说'这条预警处理好了''关闭这个预警''标记已跟进'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "alert_id": {"type": "integer", "description": "预警ID"},
                    "resolved": {"type": "boolean", "description": "true 标记已处置 / false 重新打开，默认 true"},
                    "note": {"type": "string", "description": "处置说明（可选，写入干预记录）"}
                },
                "required": ["alert_id"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "send_message_to_student",
            "description": "给名下学生发送一条一对一消息（写入会话并实时推送）。教师说'给某某发消息''通知一下某某''跟他说……'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "student_name": {"type": "string", "description": "学生姓名（支持模糊）"},
                    "content": {"type": "string", "description": "消息内容"}
                },
                "required": ["student_name", "content"]
            }
        }
    },
    # ============ 站内通知 / 消息查询：补齐教师端「查询反馈」闭环 ============
    {
        "type": "function",
        "function": {
            "name": "query_teacher_notifications",
            "description": "查询教师自己的站内通知（未读提醒、系统通知、学生请假/求助动态等）。教师说'有什么新通知''未读消息''站内通知'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "unread": {"type": "boolean", "description": "是否只看未读，默认查全部"}
                }
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "query_messages_with_student",
            "description": "查询与某名下学生的站内会话消息记录。教师说'我和某某聊过什么''看看和某某的聊天记录''他给我发过消息吗'时调用",
            "parameters": {
                "type": "object",
                "properties": {
                    "student_name": {"type": "string", "description": "学生姓名（支持模糊）"}
                },
                "required": ["student_name"]
            }
        }
    },
]
