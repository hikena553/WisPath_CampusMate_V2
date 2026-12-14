"""教师角色与账号清理（默认 dry-run，--apply 才落库）。

策略（与 docs/毕业设计功能验收与改造计划书.md 阶段 B 一致）：
1. 业务记录改挂主管理员：学生 tutor_id、请假、公告、关怀、问卷、审批、工单等；
2. 课程 teacher_id 置空，保留 Course.teacher 姓名字段；
3. 教师私有数据删除：会话、消息、通知、群成员、勋章、密码重置申请等；
4. 删除教师账号；
5. 输出清理前后计数，便于复核。

用法：
    cd backend
    python scripts/purge_teacher_role.py --dry-run
    python scripts/purge_teacher_role.py --apply

迁移前请先执行 scripts/db_backup.py --tag pre_teacher_purge。
"""
from __future__ import annotations

import argparse
import sys
from collections import defaultdict
from datetime import datetime
from pathlib import Path

BACKEND_DIR = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(BACKEND_DIR))

from sqlalchemy import func, select, text  # noqa: E402

import app.models  # noqa: F401,E402
from app.core.database import SessionLocal, Base  # noqa: E402
from app.models.user import User, UserRole  # noqa: E402

# 教师业务记录：改挂主管理员
REASSIGN_COLUMNS = {
    ("users", "tutor_id"),
    ("leave_requests", "tutor_id"),
    ("service_tickets", "approver_id"),
    ("guardian_contact_logs", "teacher_id"),
    ("homeworks", "teacher_id"),
    ("schedule_change_requests", "teacher_id"),
    ("schedule_change_requests", "applicant_id"),
    ("teacher_announcements", "teacher_id"),
    ("teacher_schedules", "teacher_id"),
    ("teacher_tasks", "teacher_id"),
    ("care_events", "teacher_id"),
    ("home_visit_records", "teacher_id"),
    ("praise_records", "teacher_id"),
    ("peer_surveys", "created_by"),
    ("peer_survey_responses", "target_teacher_id"),
    ("teacher_portfolio_items", "teacher_id"),
    ("mentor_prompt_versions", "created_by"),
    ("study_resources", "uploaded_by"),
    ("crisis_interventions", "teacher_id"),
    ("approval_flow_nodes", "approver_id"),
    ("approval_steps", "approver_id"),
    ("documents", "uploaded_by"),
    ("feedbacks", "replied_by"),
    ("groups", "creator_id"),
    ("campus_article_comments", "user_id"),
    ("campus_article_likes", "user_id"),
    ("campus_article_favorites", "user_id"),
    ("campus_article_reposts", "user_id"),
    ("lost_found_items", "user_id"),
    ("lost_found_comments", "user_id"),
    ("material_archives", "reviewer_id"),
    ("password_reset_requests", "handled_by"),
    ("schedule_change_requests", "approver_id"),
    ("notifications", "sender_id"),
    ("agent_tool_calls", "user_id"),
}

# 教师私有数据：整行删除
DELETE_USER_COLUMNS = {
    ("user_badges", "user_id"),
    ("password_reset_requests", "user_id"),
    ("follows", "follower_id"),
    ("follows", "following_id"),
    ("friend_settings", "user_id"),
    ("forum_messages", "user_id"),
    ("group_members", "user_id"),
    ("group_messages", "sender_id"),
    ("message_session_hidden", "user_id"),
    ("message_session_pins", "user_id"),
    ("notifications", "user_id"),
}

# 教师作为“学生”的误挂数据：理论上为 0，存在则删除
DELETE_AS_STUDENT = {
    ("attendances", "student_id"),
    ("homework_submissions", "student_id"),
    ("proactive_actions", "student_id"),
}

# 单独处理：课程归属置空
NULLIFY_COLUMNS = {("courses", "teacher_id")}


def _table(name: str):
    return Base.metadata.tables.get(name)


def _count_in(db, table_name: str, column: str, ids: list[int]) -> int:
    table = _table(table_name)
    if table is None or column not in table.c or not ids:
        return 0
    return int(db.execute(
        select(func.count()).select_from(table).where(table.c[column].in_(ids))
    ).scalar() or 0)


def _table_count(db, table_name: str) -> int:
    table = _table(table_name)
    if table is None:
        return 0
    return int(db.execute(select(func.count()).select_from(table)).scalar() or 0)


def main() -> int:
    parser = argparse.ArgumentParser()
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--dry-run", action="store_true", default=True)
    group.add_argument("--apply", action="store_true")
    parser.add_argument("--admin-id", type=int, default=0, help="改挂目标管理员 id，默认取最小管理员")
    args = parser.parse_args()
    apply = bool(args.apply)

    db = SessionLocal()
    try:
        teachers = db.execute(text("SELECT id FROM users WHERE role = 'TEACHER'")).fetchall()
        teacher_ids = [int(u[0]) for u in teachers]
        admin = (
            db.query(User).filter(User.id == args.admin_id, User.role == UserRole.ADMIN).first()
            if args.admin_id else
            db.query(User).filter(User.role == UserRole.ADMIN).order_by(User.id).first()
        )
        if not admin:
            print("[purge] 未找到管理员账号，终止")
            return 2
        if not teacher_ids:
            print("[purge] 没有教师账号，无需清理")
            return 0

        print(f"[purge] mode={'APPLY' if apply else 'DRY-RUN'} teachers={len(teacher_ids)} admin={admin.id}:{admin.username}")
        plan: dict[str, int] = {}

        for table_name, column in sorted(REASSIGN_COLUMNS):
            plan[f"reassign {table_name}.{column}"] = _count_in(db, table_name, column, teacher_ids)
        for table_name, column in sorted(DELETE_USER_COLUMNS):
            plan[f"delete {table_name}.{column}"] = _count_in(db, table_name, column, teacher_ids)
        for table_name, column in sorted(DELETE_AS_STUDENT):
            plan[f"delete-as-student {table_name}.{column}"] = _count_in(db, table_name, column, teacher_ids)
        for table_name, column in sorted(NULLIFY_COLUMNS):
            plan[f"nullify {table_name}.{column}"] = _count_in(db, table_name, column, teacher_ids)

        # 会话/消息单独统计
        conv_table = _table("conversations")
        conv_ids = []
        if conv_table is not None:
            conv_ids = [r[0] for r in db.execute(
                select(conv_table.c.id).where(conv_table.c.user_id.in_(teacher_ids))
            ).fetchall()]
            plan["delete conversations.user_id"] = len(conv_ids)
        msg_table = _table("messages")
        if msg_table is not None:
            plan["delete messages(sender/receiver)"] = int(db.execute(
                select(func.count()).select_from(msg_table).where(
                    (msg_table.c.sender_id.in_(teacher_ids)) | (msg_table.c.receiver_id.in_(teacher_ids))
                )
            ).scalar() or 0)

        for key, value in plan.items():
            if value:
                print(f"  {key}: {value}")
        print(f"  delete users.role=TEACHER: {len(teacher_ids)}")

        if not apply:
            print("\n[purge] DRY-RUN 完成，未修改任何数据。确认后加 --apply。")
            return 0

        # ── 1. 业务记录改挂管理员 ──
        for table_name, column in sorted(REASSIGN_COLUMNS):
            table = _table(table_name)
            if table is None or column not in table.c:
                continue
            db.execute(
                table.update().where(table.c[column].in_(teacher_ids)).values({column: admin.id})
            )
        for table_name, column in sorted(NULLIFY_COLUMNS):
            table = _table(table_name)
            if table is None or column not in table.c:
                continue
            db.execute(
                table.update().where(table.c[column].in_(teacher_ids)).values({column: None})
            )
        # teacher/tutor 类型的审批节点改管理员
        node_table = _table("approval_flow_nodes")
        if node_table is not None and "approver_type" in node_table.c:
            db.execute(
                node_table.update()
                .where(node_table.c.approver_type.in_(("teacher", "tutor")))
                .values({"approver_type": "admin", "approver_id": admin.id, "approver_role": None})
            )

        # ── 2. 删除教师私有数据 ──
        # 会话消息、引用、会话
        if conv_ids:
            cm = _table("conversation_messages")
            if cm is not None:
                msg_ids = [r[0] for r in db.execute(
                    select(cm.c.id).where(cm.c.conversation_id.in_(conv_ids))
                ).fetchall()]
                if msg_ids:
                    cite = _table("message_citations")
                    if cite is not None and "message_id" in cite.c:
                        db.execute(cite.delete().where(cite.c.message_id.in_(msg_ids)))
                    db.execute(cm.delete().where(cm.c.id.in_(msg_ids)))
            atc = _table("agent_tool_calls")
            if atc is not None and "conversation_id" in atc.c:
                db.execute(atc.delete().where(atc.c.conversation_id.in_(conv_ids)))
            db.execute(conv_table.delete().where(conv_table.c.id.in_(conv_ids)))
        if msg_table is not None:
            db.execute(msg_table.delete().where(
                (msg_table.c.sender_id.in_(teacher_ids)) | (msg_table.c.receiver_id.in_(teacher_ids))
            ))
        for table_name, column in sorted(DELETE_USER_COLUMNS | DELETE_AS_STUDENT):
            table = _table(table_name)
            if table is None or column not in table.c:
                continue
            db.execute(table.delete().where(table.c[column].in_(teacher_ids)))

        # ── 3. 删除教师账号 ──
        db.execute(User.__table__.delete().where(User.__table__.c.id.in_(teacher_ids)))
        db.commit()

        remaining = db.execute(text("SELECT COUNT(*) FROM users WHERE role = 'TEACHER'")).scalar() or 0
        print(f"[purge] DONE. remaining teachers={remaining}, users={_table_count(db, 'users')}")
        return 0
    except Exception:
        db.rollback()
        raise
    finally:
        db.close()


if __name__ == "__main__":
    raise SystemExit(main())