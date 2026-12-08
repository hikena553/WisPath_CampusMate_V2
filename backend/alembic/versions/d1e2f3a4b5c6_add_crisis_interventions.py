"""危机干预历史表

原流程把 intervention_type / intervention_note / follow_up_date 直接写在
ai_dialog_summaries 上，每次处置覆盖上一次，无法回看。新增 crisis_interventions
保留每次干预记录；旧字段继续保留以兼容存量数据与旧接口。

Revision ID: d1e2f3a4b5c6
Revises: f8a9b0c1d2e3
"""
from alembic import op
import sqlalchemy as sa

revision = "d1e2f3a4b5c6"
down_revision = "f8a9b0c1d2e3"
branch_labels = None
depends_on = None


def upgrade() -> None:
    conn = op.get_bind()
    insp = sa.inspect(conn)
    if "crisis_interventions" in insp.get_table_names():
        return
    op.create_table(
        "crisis_interventions",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column(
            "alert_id",
            sa.Integer(),
            sa.ForeignKey("ai_dialog_summaries.id"),
            nullable=False,
        ),
        sa.Column("teacher_id", sa.Integer(), nullable=False),
        sa.Column(
            "intervention_type",
            sa.Enum("谈话", "约谈家长", "转介心理咨询", "其他", name="interventiontype"),
            nullable=False,
        ),
        sa.Column("note", sa.Text(), nullable=True),
        sa.Column("follow_up_date", sa.Date(), nullable=True),
        sa.Column("created_at", sa.DateTime(), nullable=False),
    )
    op.create_index(
        "ix_crisis_interventions_alert_id", "crisis_interventions", ["alert_id"]
    )
    op.create_index(
        "ix_crisis_interventions_teacher_id", "crisis_interventions", ["teacher_id"]
    )


def downgrade() -> None:
    conn = op.get_bind()
    insp = sa.inspect(conn)
    if "crisis_interventions" in insp.get_table_names():
        op.drop_table("crisis_interventions")