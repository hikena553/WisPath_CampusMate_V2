"""P0–P10 全链路回归入口：顺序执行所有阶段的 Python 验收脚本并汇总结果。

用法：
    <python> tools/acceptance/run_all.py                # 全量
    <python> tools/acceptance/run_all.py --only java_auth_smoke java_p10_smoke
    <python> tools/acceptance/run_all.py --list

日志写入 logs/acceptance/<name>.log。任一脚本返回非 0 则最终退出码为 1。
前置：Python :8000（被保留接口/兼容后端）与 Java :8081 已启动。
"""
from __future__ import annotations

import argparse
import os
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ACC = ROOT / "tools" / "acceptance"
LOG_DIR = ROOT / "logs" / "acceptance"

ORDER = [
    "java_auth_smoke",
    "java_p1_smoke",
    "java_p2_smoke",
    "java_p3_smoke",
    "java_p4a_smoke",
    "java_p4b_smoke",
    "java_p4c_smoke",
    "java_p4d_smoke",
    "java_p4e_smoke",
    "java_p5a_smoke",
    "java_p5b_smoke",
    "java_p5c_smoke",
    "java_p5d_smoke",
    "java_p5e_smoke",
    "java_p5f_smoke",
    "java_p6a_smoke",
    "java_p6b_smoke",
    "java_p7a_smoke",
    "java_p7b_smoke",
    "java_p7c_smoke",
    "java_p8a_smoke",
    "java_p8b_smoke",
    "java_p8c_smoke",
    "java_p9a_smoke",
    "java_p9b_smoke",
    "java_p9c_smoke",
    "java_p10_smoke",
    "java_p12_smoke",
    # 创新点阶段验收（阶段一就业投递 / 阶段二情绪关怀 / 阶段三多学校+企业 / 阶段四今日达标 / 阶段五智能体接管）
    "java_career_smoke",
    "java_stage2_smoke",
    "java_stage3_smoke",
    "java_stage4_smoke",
    "java_stage5_smoke",
]

HEALTH_JAVA = "http://127.0.0.1:8081/actuator/health"
HEALTH_PY = "http://127.0.0.1:8000/api/health"


def _healthy(url: str) -> bool:
    try:
        import httpx

        r = httpx.get(url, timeout=3.0, trust_env=False)
        return r.status_code == 200
    except Exception:
        return False


def _counts(text: str) -> tuple[int, int]:
    passed = 0
    failed = 0
    for line in text.splitlines():
        if line.startswith("PASS "):
            passed += 1
        elif line.startswith("FAIL "):
            failed += 1
    return passed, failed


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", nargs="*", default=None, help="只运行指定脚本（不含 .py）")
    parser.add_argument("--list", action="store_true", help="列出脚本顺序后退出")
    args = parser.parse_args()

    names = args.only if args.only else ORDER
    if args.list:
        for n in ORDER:
            print(n)
        return 0
    missing = [n for n in names if not (ACC / f"{n}.py").exists()]
    if missing:
        print("找不到脚本:", ", ".join(missing))
        return 2

    if not (_healthy(HEALTH_JAVA) and _healthy(HEALTH_PY)):
        print(f"服务未就绪: java={_healthy(HEALTH_JAVA)} python={_healthy(HEALTH_PY)}")
        return 2

    LOG_DIR.mkdir(parents=True, exist_ok=True)
    total_pass = 0
    total_fail = 0
    failed_scripts: list[str] = []
    started = time.time()

    for name in names:
        t0 = time.time()
        proc = subprocess.run(
            [sys.executable, str(ACC / f"{name}.py")],
            cwd=str(ROOT),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=900,
        )
        out = (proc.stdout or "") + (proc.stderr or "")
        (LOG_DIR / f"{name}.log").write_text(out, encoding="utf-8")
        p, f = _counts(out)
        total_pass += p
        total_fail += f
        ok = proc.returncode == 0
        if not ok:
            failed_scripts.append(name)
        print(f"{'PASS' if ok else 'FAIL'} {name}  checks={p + f} pass={p} fail={f} rc={proc.returncode}  {time.time() - t0:.1f}s")

    print(f"\nTOTAL scripts={len(names)} failed={len(failed_scripts)} checks={total_pass + total_fail} pass={total_pass} fail={total_fail}  {time.time() - started:.1f}s")
    if failed_scripts:
        print("FAILED scripts:", ", ".join(failed_scripts))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
