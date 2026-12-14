"""学业预警 / 培养方案 / 学期目标 / 重修意向

Revision ID: d4e5f6a7b8c9
Revises: 9c1d2e3f4a5b
Create Date: 2026-12-13
"""
from alembic import op
import sqlalchemy as sa

revision = "d4e5f6a7b8c9"
down_revision = "9c1d2e3f4a5b"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "academic_warnings",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column("student_id", sa.Integer(), nullable=False),
        sa.Column("rule_code", sa.String(length=50), nullable=False),
        sa.Column("severity", sa.String(length=20), nullable=False),
        sa.Column("status", sa.String(length=20), nullable=False),
        sa.Column("semester", sa.String(length=20), nullable=False),
        sa.Column("course_name", sa.String(length=100), nullable=False),
        sa.Column("metric_json", sa.Text(), nullable=True),
        sa.Column("title", sa.String(length=200), nullable=False),
        sa.Column("detail", sa.Text(), nullable=True),
        sa.Column("first_detected_at", sa.DateTime(), nullable=False),
        sa.Column("last_evaluated_at", sa.DateTime(), nullable=False),
        sa.Column("notified_at", sa.DateTime(), nullable=True),
        sa.Column("student_ack_at", sa.DateTime(), nullable=True),
        sa.Column("closed_at", sa.DateTime(), nullable=True),
        sa.Column("closed_by", sa.Integer(), nullable=True),
        sa.Column("care_event_id", sa.Integer(), nullable=True),
        sa.Column("teacher_task_id", sa.Integer(), nullable=True),
        sa.Column("resolution_note", sa.Text(), nullable=True),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.Column("updated_at", sa.DateTime(), nullable=False),
        sa.UniqueConstraint(
            "student_id", "rule_code", "semester", "course_name",
            name="uq_academic_warning",
        ),
    )
    op.create_index("ix_academic_warnings_student_id", "academic_warnings", ["student_id"])
    op.create_index("ix_academic_warnings_rule_code", "academic_warnings", ["rule_code"])
    op.create_index("ix_academic_warnings_severity", "academic_warnings", ["severity"])
    op.create_index("ix_academic_warnings_status", "academic_warnings", ["status"])
    op.create_index("ix_academic_warnings_semester", "academic_warnings", ["semester"])

    op.create_table(
        "curriculum_plans",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column("major_id", sa.Integer(), sa.ForeignKey("majors.id"), nullable=False),
        sa.Column("enroll_year", sa.Integer(), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("version", sa.String(length=20), nullable=False),
        sa.Column("total_credits", sa.Float(), nullable=False),
        sa.Column("required_credits", sa.Float(), nullable=True),
        sa.Column("elective_credits", sa.Float(), nullable=True),
        sa.Column("practice_credits", sa.Float(), nullable=True),
        sa.Column("status", sa.String(length=20), nullable=False),
        sa.Column("published_at", sa.DateTime(), nullable=True),
        sa.Column("created_by", sa.Integer(), nullable=True),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.Column("updated_at", sa.DateTime(), nullable=False),
        sa.UniqueConstraint("major_id", "enroll_year", "version", name="uq_curriculum_plan"),
    )
    op.create_index("ix_curriculum_plans_major_id", "curriculum_plans", ["major_id"])
    op.create_index("ix_curriculum_plans_enroll_year", "curriculum_plans", ["enroll_year"])
    op.create_index("ix_curriculum_plans_status", "curriculum_plans", ["status"])
    op.create_index(
        "ix_curriculum_plans_major_year", "curriculum_plans", ["major_id", "enroll_year"]
    )

    op.create_table(
        "curriculum_plan_items",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column(
            "plan_id",
            sa.Integer(),
            sa.ForeignKey("curriculum_plans.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column("course_code", sa.String(length=30), nullable=True),
        sa.Column("course_name", sa.String(length=100), nullable=False),
        sa.Column("course_type", sa.String(length=20), nullable=False),
        sa.Column("requirement_group", sa.String(length=50), nullable=True),
        sa.Column("credit", sa.Float(), nullable=False),
        sa.Column("suggested_term", sa.Integer(), nullable=True),
        sa.Column("is_practice", sa.Boolean(), nullable=False),
        sa.Column("note", sa.String(length=200), nullable=True),
        sa.Column("sort_order", sa.Integer(), nullable=False),
        sa.UniqueConstraint("plan_id", "course_name", name="uq_curriculum_plan_item"),
    )
    op.create_index("ix_curriculum_plan_items_plan_id", "curriculum_plan_items", ["plan_id"])
    op.create_index("ix_curriculum_plan_items_course_type", "curriculum_plan_items", ["course_type"])
    op.create_index(
        "ix_curriculum_items_plan_term", "curriculum_plan_items", ["plan_id", "suggested_term"]
    )
    op.create_index(
        "ix_curriculum_items_plan_type", "curriculum_plan_items", ["plan_id", "course_type"]
    )

    op.create_table(
        "student_semester_goals",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column("student_id", sa.Integer(), nullable=False),
        sa.Column("semester", sa.String(length=20), nullable=False),
        sa.Column("target_gpa", sa.Float(), nullable=False),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.Column("updated_at", sa.DateTime(), nullable=False),
        sa.UniqueConstraint("student_id", "semester", name="uq_student_semester_goal"),
    )
    op.create_index(
        "ix_student_semester_goals_student_id", "student_semester_goals", ["student_id"]
    )

    op.create_table(
        "retake_intents",
        sa.Column("id", sa.Integer(), primary_key=True),
        sa.Column("student_id", sa.Integer(), nullable=False),
        sa.Column("course_name", sa.String(length=100), nullable=False),
        sa.Column("semester", sa.String(length=20), nullable=False),
        sa.Column("reason", sa.Text(), nullable=True),
        sa.Column("status", sa.String(length=20), nullable=False),
        sa.Column("reviewed_by", sa.Integer(), nullable=True),
        sa.Column("review_note", sa.Text(), nullable=True),
        sa.Column("created_at", sa.DateTime(), nullable=False),
        sa.Column("updated_at", sa.DateTime(), nullable=False),
        sa.UniqueConstraint(
            "student_id", "course_name", "semester", name="uq_retake_intent"
        ),
    )
    op.create_index("ix_retake_intents_student_id", "retake_intents", ["student_id"])
    op.create_index("ix_retake_intents_status", "retake_intents", ["status"])


def downgrade() -> None:
    op.drop_table("retake_intents")
    op.drop_table("student_semester_goals")
    op.drop_table("curriculum_plan_items")
    op.drop_table("curriculum_plans")
    op.drop_table("academic_warnings")
