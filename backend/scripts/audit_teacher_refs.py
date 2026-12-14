"""教师角色引用审计（只读）。

目的：在删除教师角色/账号之前，盘清数据库里所有可能引用教师 id 的列，
以及教师私有的会话/消息/通知等数据，输出可复核的清单。

用法：
    cd backend
    python scripts/audit_teacher_refs.py
    python scripts/audit_teacher_refs.py --json out.json

注意：本脚本只读，不修改任何数据。
"""
from __future__ import annotations

import argparse
import json
import sys
from collections import defaultdict
from datetime import datetime
from pathlib import Path

BACKEND_DIR = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(BACKEND_DIR))

from sqlalchemy import func, inspect, select, text  # noqa: E402

import app.models  # noqa: F401,E402  确保所有模型注册到 metadata
from app.core.database import SessionLocal, engine  # noqa: E402
from app.models.user import User, UserRole  # noqa: E402
from app.core.database import Base  # noqa: E402

# 可能指向教师用户的列名（业务外键/责任人）
CANDIDATE_COLUMNS = {
    "teacher_id",
    "tutor_id",
    "created_by",
    "reviewer_id",
    "approver_id",
    "handled_by",
    "assignee_id",
    "owner_id",
    "target_teacher_id",
    "teacher_user_id",
}
# 教师私有数据的判断列（按表名单独处理）
PRIVATE_TABLES = {
    "conversations": ("user_id",),
    "conversation_messages": ("sender_id",),
    "messages": ("sender_id", "receiver_id"),
    "notifications": ("user_id",),
    "follows": ("follower_id", "following_id"),
    "group_members": ("user_id",),
    "group_messages": ("sender_id",),
    "password_reset_requests": ("user_id",),
    "user_badges": ("user_id",),
    "forum_messages": ("user_id",),
}


def _table_columns(table):
    return {c.name for c in table.columns}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--json", default="", help="可选：结果写入 JSON 文件")
    args = parser.parse_args()

    db = SessionLocal()
    try:
        teachers = db.execute(text(
            "SELECT id, username, name, college FROM users WHERE role = 'TEACHER'"
        )).fetchall()
        teacher_ids = [int(t[0]) for t in teachers]
        admins = db.query(User).filter(User.role == UserRole.ADMIN).all()
        students = db.query(User).filter(User.role == UserRole.STUDENT).count()

        report = {
            "generated_at": datetime.now().isoformat(timespec="seconds"),
            "database": engine.url.database,
            "teacher_count": len(teachers),
            "students": students,
            "admins": [{"id": a.id, "username": a.username, "name": a.name} for a in admins],
            "teachers": [
                {"id": t[0], "username": t[1], "name": t[2], "college": t[3]} for t in teachers
            ],
            "references": [],
            "private_data": [],
            "notes": [],
        }

        if not teacher_ids:
            report["notes"].append("数据库中没有教师账号，无需清理。")
        else:
            insp = inspect(engine)
            table_names = sorted(insp.get_table_names())
            for table_name in table_names:
                if table_name not in Base.metadata.tables:
                    continue
                table = Base.metadata.tables[table_name]
                cols = _table_columns(table)
                hits = []
                for col_name in sorted(CANDIDATE_COLUMNS & cols):
                    col = table.c[col_name]
                    try:
                        cnt = db.execute(
                            select(func.count()).select_from(table).where(col.in_(teacher_ids))
                        ).scalar() or 0
                    except Exception as exc:  # 表结构漂移时不让整个审计失败
                        report["notes"].append(f"{table_name}.{col_name}: {type(exc).__name__}: {exc}")
                        continue
                    if cnt:
                        hits.append({"column": col_name, "rows": int(cnt)})
                if hits:
                    total = db.execute(select(func.count()).select_from(table)).scalar() or 0
                    report["references"].append({
                        "table": table_name,
                        "total_rows": int(total),
                        "hits": hits,
                    })

            for table_name, col_names in PRIVATE_TABLES.items():
                if table_name not in Base.metadata.tables:
                    continue
                table = Base.metadata.tables[table_name]
                cols = _table_columns(table)
                for col_name in col_names:
                    if col_name not in cols:
                        continue
                    col = table.c[col_name]
                    try:
                        cnt = db.execute(
                            select(func.count()).select_from(table).where(col.in_(teacher_ids))
                        ).scalar() or 0
                    except Exception as exc:
                        report["notes"].append(f"{table_name}.{col_name}: {type(exc).__name__}: {exc}")
                        continue
                    if cnt:
                        report["private_data"].append({
                            "table": table_name,
                            "column": col_name,
                            "rows": int(cnt),
                        })

            # 学生-辅导员绑定单独列出，便于决定改挂管理员还是置空
            bound = db.query(User).filter(User.tutor_id.in_(teacher_ids)).all()
            report["students_bound_to_teacher"] = len(bound)
            report["students_without_tutor"] = db.query(User).filter(
                User.role == UserRole.STUDENT, User.tutor_id.is_(None)
            ).count()

        payload = json.dumps(report, ensure_ascii=False, indent=2)
        print(payload)
        if args.json:
            Path(args.json).write_text(payload, encoding="utf-8")
            print(f"\n[audit] written -> {args.json}")
        return 0
    finally:
        db.close()


if __name__ == "__main__":
    raise SystemExit(main())