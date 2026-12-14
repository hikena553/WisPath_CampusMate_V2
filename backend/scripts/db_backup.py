"""数据库全量备份脚本（迁移/清理前使用）。

用法：
    cd backend
    python scripts/db_backup.py --tag pre_teacher_purge

默认调用 mysqldump，输出到仓库根目录 backup/ 下；只读取 DATABASE_URL，
不把密码打印到终端。备份文件名带时间戳，避免覆盖历史备份。
"""
from __future__ import annotations

import argparse
import os
import shutil
import subprocess
import sys
import tempfile
from datetime import datetime
from pathlib import Path
from urllib.parse import unquote, urlparse

BACKEND_DIR = Path(__file__).resolve().parents[1]
REPO_DIR = BACKEND_DIR.parent
sys.path.insert(0, str(BACKEND_DIR))

from app.core.config import settings  # noqa: E402


def _parse_mysql_url(url: str) -> dict:
    parsed = urlparse(url)
    if parsed.scheme not in {"mysql", "mysql+pymysql"}:
        raise SystemExit(f"仅支持 MySQL 备份，当前 DATABASE_URL scheme={parsed.scheme}")
    return {
        "host": parsed.hostname or "127.0.0.1",
        "port": str(parsed.port or 3306),
        "user": unquote(parsed.username or ""),
        "password": unquote(parsed.password or ""),
        "database": (parsed.path or "/").lstrip("/"),
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tag", default="backup", help="备份文件名标签")
    parser.add_argument("--out-dir", default=str(REPO_DIR / "backup"))
    args = parser.parse_args()

    dump = shutil.which("mysqldump")
    if not dump:
        raise SystemExit("未找到 mysqldump，请安装 MySQL 客户端或加入 PATH")

    cfg = _parse_mysql_url(settings.DATABASE_URL)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
    out_file = out_dir / f"{cfg['database']}_{args.tag}_{stamp}.sql"

    # 用临时 defaults 文件传密码，避免出现在命令行参数里
    fd, cnf_path = tempfile.mkstemp(prefix="mysql_backup_", suffix=".cnf")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            fh.write("[client]\n")
            fh.write(f"host={cfg['host']}\n")
            fh.write(f"port={cfg['port']}\n")
            fh.write(f"user={cfg['user']}\n")
            fh.write(f"password={cfg['password']}\n")
            fh.write("default-character-set=utf8mb4\n")

        cmd = [
            dump,
            f"--defaults-extra-file={cnf_path}",
            "--single-transaction",
            "--quick",
            "--routines",
            "--triggers",
            "--set-gtid-purged=OFF",
            "--default-character-set=utf8mb4",
            cfg["database"],
        ]
        print(f"[backup] dumping {cfg['database']} -> {out_file}")
        with out_file.open("wb") as fh:
            proc = subprocess.run(cmd, stdout=fh, stderr=subprocess.PIPE)
        if proc.returncode != 0:
            out_file.unlink(missing_ok=True)
            err = proc.stderr.decode("utf-8", errors="replace")[:1000]
            raise SystemExit(f"mysqldump 失败：{err}")
    finally:
        try:
            os.unlink(cnf_path)
        except OSError:
            pass

    size_mb = out_file.stat().st_size / 1024 / 1024
    print(f"[backup] done: {out_file} ({size_mb:.2f} MB)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())