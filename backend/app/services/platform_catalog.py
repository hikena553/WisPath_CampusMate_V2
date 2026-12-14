"""外部学习平台接入目录。

平台接入格式（同时见 docs/外部学习平台接入格式.md）：

    key          稳定标识，落库到 external_platforms.connector_key
    name         展示名
    category     mooc / coding / english / exam / task / other
    domains      可识别的域名（含子域）
    deep_link    打开平台的外链
    metrics      可回填的学习指标：minutes / count / score / progress / times
    data_mode    manual=深链+手动回填；api=预留自动同步
    description  一句话说明该平台记什么

当前所有平台都是 manual：系统不抓取第三方账号数据，只负责识别网址、
打开平台、把学生回填的分钟/题数/成绩写进计划与周报。以后接自动同步时，
在目录里把 data_mode 改成 api，并补同步适配器即可，前端与任务模型不用改。
"""
from __future__ import annotations

from urllib.parse import urlsplit

METRIC_LABELS = {
    "minutes": "分钟",
    "count": "题数/数量",
    "score": "得分",
    "progress": "进度",
    "times": "次数",
}

CATEGORY_LABELS = {
    "mooc": "慕课",
    "coding": "算法",
    "english": "英语",
    "exam": "考试",
    "task": "待办",
    "other": "综合",
}

#: 平台目录。顺序即平台卡的默认排序。
PLATFORM_SPECS: list[dict] = [
    {
        "key": "icourse163",
        "name": "中国大学MOOC",
        "category": "mooc",
        "domains": ["icourse163.org"],
        "deep_link": "https://www.icourse163.org/",
        "metrics": ["minutes", "progress", "score"],
        "data_mode": "manual",
        "description": "慕课学习：时长、课程进度、测验成绩",
    },
    {
        "key": "xuetangx",
        "name": "学堂在线",
        "category": "mooc",
        "domains": ["xuetangx.com"],
        "deep_link": "https://www.xuetangx.com/",
        "metrics": ["minutes", "progress", "score"],
        "data_mode": "manual",
        "description": "慕课学习：时长、章节进度、考试成绩",
    },
    {
        "key": "netease_open",
        "name": "网易公开课",
        "category": "mooc",
        "domains": ["open.163.com"],
        "deep_link": "https://open.163.com/",
        "metrics": ["minutes", "count"],
        "data_mode": "manual",
        "description": "公开课：观看时长、课程数",
    },
    {
        "key": "coursera",
        "name": "Coursera",
        "category": "mooc",
        "domains": ["coursera.org"],
        "deep_link": "https://www.coursera.org/",
        "metrics": ["minutes", "progress", "score"],
        "data_mode": "manual",
        "description": "在线课程：时长、进度、作业得分",
    },
    {
        "key": "edx",
        "name": "edX",
        "category": "mooc",
        "domains": ["edx.org"],
        "deep_link": "https://www.edx.org/",
        "metrics": ["minutes", "progress", "score"],
        "data_mode": "manual",
        "description": "在线课程：时长、进度、测验成绩",
    },
    {
        "key": "leetcode",
        "name": "力扣 LeetCode",
        "category": "coding",
        "domains": ["leetcode.cn", "leetcode.com"],
        "deep_link": "https://leetcode.cn/problemset/",
        "metrics": ["count", "minutes"],
        "data_mode": "manual",
        "description": "刷题记录：通过题数、投入分钟",
    },
    {
        "key": "luogu",
        "name": "洛谷",
        "category": "coding",
        "domains": ["luogu.com.cn"],
        "deep_link": "https://www.luogu.com.cn/problem/list",
        "metrics": ["count", "minutes"],
        "data_mode": "manual",
        "description": "算法题：通过题数、投入分钟",
    },
    {
        "key": "nowcoder",
        "name": "牛客网",
        "category": "coding",
        "domains": ["nowcoder.com"],
        "deep_link": "https://www.nowcoder.com/",
        "metrics": ["count", "minutes", "score"],
        "data_mode": "manual",
        "description": "笔试题/面经：题数、时长、测评得分",
    },
    {
        "key": "codeforces",
        "name": "Codeforces",
        "category": "coding",
        "domains": ["codeforces.com"],
        "deep_link": "https://codeforces.com/problemset",
        "metrics": ["count", "minutes", "score"],
        "data_mode": "manual",
        "description": "算法竞赛：过题数、比赛得分",
    },
    {
        "key": "shanbay",
        "name": "扇贝",
        "category": "english",
        "domains": ["shanbay.com"],
        "deep_link": "https://www.shanbay.com/",
        "metrics": ["count", "minutes", "score"],
        "data_mode": "manual",
        "description": "单词/听力：词数、分钟、正确率",
    },
    {
        "key": "baicizhan",
        "name": "百词斩",
        "category": "english",
        "domains": ["baicizhan.com"],
        "deep_link": "https://www.baicizhan.com/",
        "metrics": ["count", "minutes"],
        "data_mode": "manual",
        "description": "单词打卡：词数、分钟",
    },
    {
        "key": "maimemo",
        "name": "墨墨背单词",
        "category": "english",
        "domains": ["maimemo.com"],
        "deep_link": "https://www.maimemo.com/",
        "metrics": ["count", "minutes"],
        "data_mode": "manual",
        "description": "单词记忆：复习词数、分钟",
    },
    {
        "key": "liulishuo",
        "name": "流利说",
        "category": "english",
        "domains": ["liulishuo.com"],
        "deep_link": "https://www.liulishuo.com/",
        "metrics": ["minutes", "score"],
        "data_mode": "manual",
        "description": "口语练习：分钟、评测得分",
    },
    {
        "key": "fenbi",
        "name": "粉笔",
        "category": "exam",
        "domains": ["fenbi.com"],
        "deep_link": "https://www.fenbi.com/",
        "metrics": ["count", "score", "minutes"],
        "data_mode": "manual",
        "description": "刷题/模考：题数、得分、时长",
    },
    {
        "key": "cet",
        "name": "四六级考试网",
        "category": "exam",
        "domains": ["cet.neea.edu.cn", "neea.edu.cn"],
        "deep_link": "https://cet.neea.edu.cn/",
        "metrics": ["score", "count", "minutes"],
        "data_mode": "manual",
        "description": "四六级：模考得分、套题数",
    },
    {
        "key": "kaoyan",
        "name": "考研帮",
        "category": "exam",
        "domains": ["kaoyan.com"],
        "deep_link": "https://www.kaoyan.com/",
        "metrics": ["minutes", "count", "score"],
        "data_mode": "manual",
        "description": "考研复习：时长、题数、模考分",
    },
    {
        "key": "chaoxing",
        "name": "学习通",
        "category": "mooc",
        "domains": ["chaoxing.com"],
        "deep_link": "https://www.chaoxing.com/",
        "metrics": ["minutes", "progress", "score"],
        "data_mode": "manual",
        "description": "课程学习：时长、章节进度、测验分",
    },
    {
        "key": "zhihuishu",
        "name": "智慧树",
        "category": "mooc",
        "domains": ["zhihuishu.com"],
        "deep_link": "https://www.zhihuishu.com/",
        "metrics": ["minutes", "progress", "score"],
        "data_mode": "manual",
        "description": "共享课：时长、进度、考试分",
    },
    {
        "key": "bilibili",
        "name": "哔哩哔哩",
        "category": "other",
        "domains": ["bilibili.com", "b23.tv"],
        "deep_link": "https://www.bilibili.com/",
        "metrics": ["minutes", "count"],
        "data_mode": "manual",
        "description": "视频学习：观看分钟、课程数",
    },
    {
        "key": "study163",
        "name": "网易云课堂",
        "category": "mooc",
        "domains": ["study.163.com"],
        "deep_link": "https://study.163.com/",
        "metrics": ["minutes", "progress", "score"],
        "data_mode": "manual",
        "description": "技能课程：时长、进度、作业分",
    },
    {
        "key": "weread",
        "name": "微信读书",
        "category": "other",
        "domains": ["weread.qq.com"],
        "deep_link": "https://weread.qq.com/",
        "metrics": ["minutes", "count"],
        "data_mode": "manual",
        "description": "阅读：阅读分钟、章节/书籍数",
    },
    {
        "key": "todoist",
        "name": "Todoist",
        "category": "task",
        "domains": ["todoist.com"],
        "deep_link": "https://todoist.com/",
        "metrics": ["count", "minutes", "times"],
        "data_mode": "manual",
        "description": "待办执行：完成数、投入分钟、次数",
    },
    {
        "key": "dida365",
        "name": "滴答清单",
        "category": "task",
        "domains": ["dida365.com"],
        "deep_link": "https://dida365.com/",
        "metrics": ["count", "minutes", "times"],
        "data_mode": "manual",
        "description": "待办执行：完成数、投入分钟、次数",
    },
    {
        "key": "forest",
        "name": "Forest",
        "category": "task",
        "domains": ["forestapp.cc"],
        "deep_link": "https://www.forestapp.cc/",
        "metrics": ["minutes", "times"],
        "data_mode": "manual",
        "description": "专注森林：专注分钟、次数",
    },
]

_SPEC_BY_KEY = {s["key"]: s for s in PLATFORM_SPECS}


def platform_specs() -> list[dict]:
    """返回目录副本，供接口序列化，避免调用方改到模块常量。"""
    return [dict(spec, domains=list(spec["domains"]), metrics=list(spec["metrics"])) for spec in PLATFORM_SPECS]


def spec_by_key(key: str | None) -> dict | None:
    return _SPEC_BY_KEY.get((key or "").strip())


def normalize_host(host: str | None) -> str:
    host = (host or "").strip().lower().rstrip(".")
    if host.startswith("www."):
        host = host[4:]
    return host


def normalize_url(raw: str | None) -> tuple[str | None, str | None, str | None]:
    """校验并归一化学生粘贴的网址。

    返回 (normalized_url, host, error)。只接受 http/https，禁止带账号密码；
    host 统一小写、去尾点、去 www. 前缀，便于和目录/已有平台比对。
    """
    text = (raw or "").strip()
    if not text:
        return None, None, "请输入平台网址"
    if " " in text or "\n" in text:
        return None, None, "网址不能包含空格"
    parts = urlsplit(text)
    if parts.scheme not in ("http", "https"):
        return None, None, "只支持 http/https 网址"
    if not parts.hostname:
        return None, None, "网址缺少域名"
    if parts.username or parts.password:
        return None, None, "网址不能包含账号密码"
    host = normalize_host(parts.hostname)
    if "." not in host:
        return None, None, "域名格式不正确"
    try:
        port = f":{parts.port}" if parts.port else ""
    except ValueError:
        return None, None, "端口不合法"
    path = parts.path or "/"
    normalized = f"{parts.scheme}://{host}{port}{path}"
    if parts.query:
        normalized += f"?{parts.query}"
    return normalized, host, None


def host_matches(host: str, domain: str | None) -> bool:
    """host 等于域名或为其子域。"""
    host = normalize_host(host)
    domain = normalize_host(domain)
    if not host or not domain:
        return False
    return host == domain or host.endswith("." + domain)


def match_spec(host: str) -> dict | None:
    for spec in PLATFORM_SPECS:
        if any(host_matches(host, d) for d in spec["domains"]):
            return spec
    return None


def spec_metrics(spec: dict | None) -> list[str]:
    if not spec:
        return ["minutes"]
    metrics = spec.get("metrics") or ["minutes"]
    return [m for m in metrics if m in METRIC_LABELS]


def parse_metrics(raw: str | None) -> list[str]:
    items = [m.strip() for m in (raw or "").split(",") if m.strip()]
    metrics = [m for m in items if m in METRIC_LABELS]
    return metrics or ["minutes"]
