"""教师角色下线：users.role 枚举移除 TEACHER

Revision ID: a0b1c2d3e4f5
Revises: f9a0b1c2d3e4

注意：本迁移只收缩枚举，不负责删除教师账号。执行前必须先运行：
    python scripts/purge_teacher_role.py --dry-run
    python scripts/purge_teacher_role.py --apply
否则遇到残留的 TEACHER 行会直接失败，避免把教师静默提升为管理员。
"""
from alembic import op
import sqlalchemy as sa

revision = "a0b1c2d3e4f5"
down_revision = "f9a0b1c2d3e4"
branch_labels = None
depends_on = None


def _dialect() -> str:
    return op.get_bind().dialect.name


def upgrade() -> None:
    conn = op.get_bind()
    if _dialect() == "sqlite":
        # SQLite 下 SQLAlchemy Enum 以 VARCHAR 存储，无需收缩
        return
    remaining = conn.execute(sa.text("SELECT COUNT(*) FROM users WHERE role = 'TEACHER'")).scalar()
    if remaining:
        raise RuntimeError(
            f"仍有 {remaining} 个 TEACHER 账号，请先运行 scripts/purge_teacher_role.py --apply"
        )
    op.execute(
        "ALTER TABLE users MODIFY COLUMN role "
        "ENUM('STUDENT','ADMIN','MEDIA') NOT NULL"
    )


def downgrade() -> None:
    if _dialect() == "sqlite":
        return
    op.execute(
        "ALTER TABLE users MODIFY COLUMN role "
        "ENUM('STUDENT','TEACHER','ADMIN','MEDIA') NOT NULL"
    )