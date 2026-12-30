"""阶段三：多学校维度 + 企业角色

- 新增 schools 表并预置绵阳城市学院（内置）与 4 所示例高校；
- users 增加 school_id（可空 → 校外人员）与 company_name（企业名称）；
- users.role 枚举扩展 ENTERPRISE；
- feed_sources 增加 school_id（空 = 通用源，非空 = 归属学校源）；
- 历史数据：现有学生默认归属绵阳城市学院，学历统一为 专科 / 本科 / 研究生 枚举。

Revision ID: f7e6d5c4b3a2
Revises: c3e4f5a6b7c8
"""
from alembic import op
import sqlalchemy as sa


revision = 'f7e6d5c4b3a2'
down_revision = 'c3e4f5a6b7c8'
branch_labels = None
depends_on = None

SEED_SCHOOLS = [
    ('绵阳城市学院', 'mycc', '四川', '绵阳', 1, 0),
    ('西南科技大学', 'swust', '四川', '绵阳', 1, 10),
    ('绵阳师范学院', 'mnu', '四川', '绵阳', 1, 20),
    ('四川大学', 'scu', '四川', '成都', 1, 30),
    ('电子科技大学', 'uestc', '四川', '成都', 1, 40),
]


def upgrade() -> None:
    bind = op.get_bind()
    _is_mysql = bind.dialect.name == "mysql"
    inspector = sa.inspect(bind)
    tables = set(inspector.get_table_names())

    if 'schools' not in tables:
        op.create_table(
            'schools',
            sa.Column('id', sa.Integer(), primary_key=True),
            sa.Column('name', sa.String(length=100), nullable=False, comment='学校名称'),
            sa.Column('code', sa.String(length=40), nullable=False, comment='学校代码'),
            sa.Column('province', sa.String(length=40), nullable=True, comment='省份'),
            sa.Column('city', sa.String(length=40), nullable=True, comment='城市'),
            sa.Column('status', sa.String(length=20), nullable=False, server_default='active', comment='active/disabled'),
            sa.Column('is_builtin', sa.Boolean(), nullable=False, server_default=sa.text('0'), comment='内置学校'),
            sa.Column('sort_order', sa.Integer(), nullable=False, server_default='0'),
            sa.Column('created_at', sa.DateTime(), nullable=False, server_default=sa.func.now()),
            sa.Column('updated_at', sa.DateTime(), nullable=False, server_default=sa.func.now()),
            sa.UniqueConstraint('code', name='uq_schools_code'),
            sa.UniqueConstraint('name', name='uq_schools_name'),
        )
    _insert = "INSERT IGNORE" if _is_mysql else "INSERT OR IGNORE"
    _ts = "NOW()" if _is_mysql else "CURRENT_TIMESTAMP"
    for name, code, province, city, is_builtin, sort_order in SEED_SCHOOLS:
        bind.execute(
            sa.text(
                f"{_insert} INTO schools (name, code, province, city, status, is_builtin, sort_order, created_at, updated_at) "
                f"VALUES (:name, :code, :province, :city, 'active', :is_builtin, :sort_order, {_ts}, {_ts})"
            ),
            {'name': name, 'code': code, 'province': province, 'city': city,
             'is_builtin': is_builtin, 'sort_order': sort_order},
        )

    user_cols = {c['name'] for c in sa.inspect(bind).get_columns('users')}
    if 'school_id' not in user_cols:
        op.add_column('users', sa.Column('school_id', sa.Integer(), nullable=True, comment='所属学校，空 = 校外人员'))
    if 'company_name' not in user_cols:
        op.add_column('users', sa.Column('company_name', sa.String(length=100), nullable=True, comment='企业名称（企业账号）'))
    user_indexes = {idx['name'] for idx in sa.inspect(bind).get_indexes('users')}
    if 'ix_users_school_id' not in user_indexes:
        op.create_index('ix_users_school_id', 'users', ['school_id'], unique=False)

    if _is_mysql:
        role_type = bind.execute(
            sa.text("SELECT COLUMN_TYPE FROM information_schema.COLUMNS "
                    "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users' AND COLUMN_NAME = 'role'")
        ).scalar()
        if role_type and 'ENTERPRISE' not in str(role_type):
            bind.execute(sa.text(
                "ALTER TABLE users MODIFY COLUMN role ENUM('STUDENT','ADMIN','MEDIA','ENTERPRISE') NOT NULL"
            ))

    # 历史用户归属：现有学生默认绵阳城市学院；学历脏数据统一归并为枚举值
    mycc_id = bind.execute(sa.text("SELECT id FROM schools WHERE code = 'mycc'")).scalar()
    if mycc_id:
        bind.execute(
            sa.text("UPDATE users SET school_id = :sid WHERE role = 'STUDENT' AND school_id IS NULL"),
            {'sid': mycc_id},
        )
    bind.execute(sa.text(
        "UPDATE users SET education = '本科' WHERE education IS NULL OR education = '' "
        "OR education NOT IN ('专科', '本科', '研究生')"
    ))

    feed_cols = {c['name'] for c in sa.inspect(bind).get_columns('feed_sources')}
    if 'school_id' not in feed_cols:
        op.add_column('feed_sources', sa.Column('school_id', sa.Integer(), nullable=True, comment='归属学校，空 = 通用源'))
    feed_indexes = {idx['name'] for idx in sa.inspect(bind).get_indexes('feed_sources')}
    if 'ix_feed_sources_school_id' not in feed_indexes:
        op.create_index('ix_feed_sources_school_id', 'feed_sources', ['school_id'], unique=False)


def downgrade() -> None:
    bind = op.get_bind()
    bind.execute(sa.text("UPDATE users SET role = 'STUDENT' WHERE role = 'ENTERPRISE'"))
    bind.execute(sa.text(
        "ALTER TABLE users MODIFY COLUMN role ENUM('STUDENT','ADMIN','MEDIA') NOT NULL"
    ))
    inspector = sa.inspect(bind)
    user_indexes = {idx['name'] for idx in inspector.get_indexes('users')}
    if 'ix_users_school_id' in user_indexes:
        op.drop_index('ix_users_school_id', table_name='users')
    user_cols = {c['name'] for c in inspector.get_columns('users')}
    if 'school_id' in user_cols:
        op.drop_column('users', 'school_id')
    if 'company_name' in user_cols:
        op.drop_column('users', 'company_name')
    feed_indexes = {idx['name'] for idx in inspector.get_indexes('feed_sources')}
    if 'ix_feed_sources_school_id' in feed_indexes:
        op.drop_index('ix_feed_sources_school_id', table_name='feed_sources')
    feed_cols = {c['name'] for c in inspector.get_columns('feed_sources')}
    if 'school_id' in feed_cols:
        op.drop_column('feed_sources', 'school_id')
    if 'schools' in set(inspector.get_table_names()):
        op.drop_table('schools')
