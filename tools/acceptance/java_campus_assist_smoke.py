"""资讯正文底部摘要卡与全文译文接口冒烟。

覆盖：
- 鉴权：未登录 401；非校内白名单链接 400；
- Java 8081 直连：摘要非空、二次请求缓存秒回；全文译文逐段 pairs 完整且英文有效；
- 指定 target_lang=zh 与自动目标语言切换；
- Python 8000 兼容层同构接口；
- 经 Vite 5173 绞杀分流代理访问命中 Java 新端点。

运行：C:/Users/29199/.workbuddy/binaries/python/envs/default/Scripts/python.exe tools/acceptance/java_campus_assist_smoke.py
"""
from __future__ import annotations

import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402
from java_p5b_smoke import JAVA, login  # noqa: E402

PY = "http://127.0.0.1:8000"
VITE = "http://localhost:5173"
FALLBACK_URL = "https://jwc.mycc.edu.cn/info/1011/4203.htm"

results: list[tuple[str, bool, str]] = []


def check(name: str, ok: bool, detail: str = ""):
    results.append((name, bool(ok), detail))
    print(f"{'PASS' if ok else 'FAIL'} {name}" + (f" :: {detail}" if detail else ""))


def main() -> int:
    token, _user = login(JAVA, "2024001", "123456")
    check("登录学生账号", bool(token))
    if not token:
        return 1
    headers = {"Authorization": f"Bearer {token}", "X-Requested-With": "XMLHttpRequest"}

    with httpx.Client(trust_env=False, timeout=90) as c:
        # 1. 未登录拦截
        for base, label in ((JAVA, "Java"), (PY, "Python")):
            r1 = c.get(f"{base}/api/campus/reader/summary", params={"url": FALLBACK_URL})
            r2 = c.post(f"{base}/api/campus/reader/translate", json={"url": FALLBACK_URL})
            check(f"{label} 未登录访问摘要/译文返回 401", r1.status_code == 401 and r2.status_code == 401,
                  f"summary={r1.status_code} translate={r2.status_code}")

        # 2. 动态挑一条正文资讯（列栏目列表 links，再挑一条 article）
        article_url = FALLBACK_URL
        lr = c.get(f"{JAVA}/api/campus/reader", params={"url": "https://jwc.mycc.edu.cn/jwgl/tzgg.htm"}, headers=headers)
        if lr.status_code == 200 and isinstance(lr.json(), dict):
            links = lr.json().get("links") or []
            for item in links[:6]:
                u = item.get("url") or ""
                if "/info/" in u:
                    rr = c.get(f"{JAVA}/api/campus/reader", params={"url": u}, headers=headers)
                    if rr.status_code == 200 and rr.json().get("kind") == "article":
                        article_url = u
                        break
        check("找到可测试正文资讯", article_url.startswith("https://"), article_url)

        # 3. 摘要（Java）
        t0 = time.time()
        s1 = c.get(f"{JAVA}/api/campus/reader/summary", params={"url": article_url}, headers=headers)
        dt1 = time.time() - t0
        j1 = s1.json() if s1.status_code == 200 else {}
        summary = (j1.get("summary") or "").strip()
        check("Java 摘要接口 200 且摘要非空", s1.status_code == 200 and len(summary) >= 15,
              f"{dt1:.2f}s len={len(summary)} ai={j1.get('ai_generated')} :: {summary[:60]}")
        t0 = time.time()
        s2 = c.get(f"{JAVA}/api/campus/reader/summary", params={"url": article_url}, headers=headers)
        dt2 = time.time() - t0
        check("摘要缓存命中一致且秒回", s2.status_code == 200 and s2.json().get("summary") == summary and dt2 < 2.0,
              f"cached={dt2:.3f}s")

        # 4. 译文（Java）：默认自动英文
        t0 = time.time()
        tr = c.post(f"{JAVA}/api/campus/reader/translate", json={"url": article_url}, headers=headers)
        dtt = time.time() - t0
        jt = tr.json() if tr.status_code == 200 else {}
        pairs = jt.get("pairs") or []
        diffs = sum(1 for p in pairs if p.get("translated") and p.get("translated") != p.get("source"))
        en_chars = sum(1 for ch in (jt.get("translation_text") or "") if ch.isascii() and ch.isalpha())
        check("Java 默认译文接口 200 且 target_lang=en", tr.status_code == 200 and jt.get("target_lang") == "en",
              f"{dtt:.2f}s provider={jt.get('provider')} pairs={len(pairs)}")
        check("译文逐段完整且多数已翻成英文", len(pairs) >= 1 and diffs / max(1, len(pairs)) >= 0.7 and en_chars >= 40,
              f"changed={diffs}/{len(pairs)} en_alpha={en_chars}")
        check("译文含对照源文且不返回空文本", all(p.get("source") and p.get("translated") for p in pairs),
              f"title_translated={(jt.get('title_translated') or '')[:60]}")

        # 5. 显式切中文目标 + 第二次缓存
        tr_zh = c.post(f"{JAVA}/api/campus/reader/translate",
                       json={"url": article_url, "target_lang": "zh"}, headers=headers)
        t0 = time.time()
        tr_en2 = c.post(f"{JAVA}/api/campus/reader/translate", json={"url": article_url}, headers=headers)
        dt_c = time.time() - t0
        check("指定 target_lang=zh 生效", tr_zh.status_code == 200 and tr_zh.json().get("target_lang") == "zh")
        check("译文缓存命中秒回且结果一致", tr_en2.status_code == 200 and tr_en2.json().get("pairs") == pairs and dt_c < 2.0,
              f"{dt_c:.3f}s")

        # 6. Python 兼容层同构接口
        sp = c.get(f"{PY}/api/campus/reader/summary", params={"url": article_url}, headers=headers)
        trp = c.post(f"{PY}/api/campus/reader/translate", json={"url": article_url}, headers=headers)
        jsp = sp.json() if sp.status_code == 200 else {}
        jtp = trp.json() if trp.status_code == 200 else {}
        check("Python 兼容层摘要 200 非空", sp.status_code == 200 and len(jsp.get("summary") or "") >= 15)
        check("Python 兼容层译文 200 且 pairs 有效",
              trp.status_code == 200 and len(jtp.get("pairs") or []) >= 1
              and any((p.get("translated") or "") != (p.get("source") or "") for p in jtp.get("pairs", [])),
              f"pairs={len(jtp.get('pairs') or [])} provider={jtp.get('provider')}")

        # 7. 非白名单外链拦截
        bad_url = "https://example.com/news/1"
        b1 = c.get(f"{JAVA}/api/campus/reader/summary", params={"url": bad_url}, headers=headers)
        b2 = c.post(f"{JAVA}/api/campus/reader/translate", json={"url": bad_url}, headers=headers)
        check("Java 非校内域名拒绝（400）", b1.status_code == 400 and b2.status_code == 400,
              f"{b1.status_code}/{b2.status_code}")

        # 8. Vite 绞杀代理端到端
        pv = c.get(f"{VITE}/api/campus/reader/summary", params={"url": article_url}, headers=headers)
        check("Vite 代理转发摘要到 Java（200）", pv.status_code == 200 and pv.json().get("summary"),
              f"status={pv.status_code}")

    failed = [r for r in results if not r[1]]
    print(f"\n==== 资讯摘要与译文接口冒烟：{len(results) - len(failed)}/{len(results)} 通过 ====")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
