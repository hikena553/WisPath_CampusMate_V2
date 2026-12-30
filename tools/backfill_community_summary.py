"""一次性补热交流社区资讯帖的摘要与封面。

背景：资讯帖摘要与原文封面原先只在「点进详情」时才抓原文生成，导致列表里
既没有摘要也没有封面图。现在改成入库后预热落库（summary/summary_ai + 封面回填 images），
本脚本把存量还没预热的资讯帖补一遍，避免用户首次浏览时仍要等。

用法：python tools/backfill_community_summary.py
前提：Java 8081 正在运行（POST /api/community/posts/{id}/summary 会走落库逻辑）。
"""
from __future__ import annotations

import sys
import time
from pathlib import Path

import httpx

JAVA = "http://127.0.0.1:8081"
HEADERS = {"X-Requested-With": "XMLHttpRequest"}


def main() -> int:
    r = httpx.post(
        f"{JAVA}/api/auth/login",
        json={"username": "2024001", "password": "123456"},
        headers=HEADERS,
        timeout=15,
        trust_env=False,
    )
    if r.status_code != 200:
        print("登录失败", r.status_code, r.text[:200])
        return 1
    token = r.json()["access_token"]
    h = {**HEADERS, "Authorization": f"Bearer {token}"}

    # 分页拉全部「资讯」帖
    posts: list[dict] = []
    page = 1
    while True:
        resp = httpx.get(
            f"{JAVA}/api/community/posts",
            params={"category": "资讯", "page": page, "page_size": 50, "sort": "new"},
            headers=h,
            timeout=30,
            trust_env=False,
        )
        resp.raise_for_status()
        batch = resp.json()
        posts.extend(batch)
        if len(batch) < 50:
            break
        page += 1

    pending = [p for p in posts if not (p.get("summary") or "").strip()]
    print(f"资讯帖共 {len(posts)} 条，待补热 {len(pending)} 条", flush=True)

    filled = 0
    with_cover = 0
    t0 = time.time()
    for i, p in enumerate(pending, 1):
        pid = p["id"]
        try:
            s = httpx.get(
                f"{JAVA}/api/community/posts/{pid}/summary",
                headers=h,
                timeout=40,
                trust_env=False,
            )
            if s.status_code == 200:
                body = s.json()
                if (body.get("summary") or "").strip():
                    filled += 1
                if (body.get("cover_image") or "").strip():
                    with_cover += 1
        except Exception as e:  # noqa: BLE001
            print(f"  [{i}/{len(pending)}] 帖子 {pid} 失败：{e}", flush=True)
            continue
        if i % 10 == 0 or i == len(pending):
            print(
                f"  进度 {i}/{len(pending)}｜有摘要 {filled}｜有封面 {with_cover}"
                f"｜耗时 {time.time() - t0:.1f}s",
                flush=True,
            )

    print(f"完成：补出摘要 {filled} 条，补出封面 {with_cover} 条", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
