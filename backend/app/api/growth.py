from collections import defaultdict
from datetime import datetime, date

import json

from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy import func
from sqlalchemy.orm import Session
from app.core.database import get_db
from app.models.growth import GrowthRecord, StudentProject
from app.models.user import User, UserRole
from app.models.academic import Grade
from app.models.leave import LeaveRequest
from app.schemas.growth import GrowthRecordCreate, GrowthRecordUpdate, GrowthRecordOut, GrowthProfileOut, RadarDimension, MonthlyStat, GpaPoint, StudentProjectCreate, StudentProjectOut
from app.schemas.user import SkillsUpdate
from app.core.deps import get_current_user
from app.services.scoring import calc_radar_score, get_radar_dimensions, get_record_type_counts, TYPE_LABELS
from app.services.growth_tags import derive_growth_tags
from app.utils.enum_helpers import safe_enum_val

router = APIRouter(prefix="/api/growth", tags=["growth"])


def _parse_date(d: str | None) -> date | None:
    if not d:
        return None
    if isinstance(d, date):
        return d
    return datetime.strptime(d, "%Y-%m-%d").date()


@router.get("/profile", response_model=GrowthProfileOut)
def get_growth_profile(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    sid = current_user.id
    records = db.query(GrowthRecord).filter(GrowthRecord.student_id == sid).all()
    grades = db.query(Grade).filter(Grade.student_id == sid).all()

    # 技能与兴趣由绵小城依据成长档案自动归纳，每条标签都带来源证据（只读，供学生查看与溯源）
    tags = derive_growth_tags(db, current_user, records=records, grades=grades)
    skills = [t["name"] for t in tags["skills"]]
    interests = [t["name"] for t in tags["interests"]]

    # 按类型统计
    type_counts = get_record_type_counts(records)
    stats_by_type = [{"name": TYPE_LABELS.get(k, k), "value": v} for k, v in type_counts.items()]

    # 月度趋势（最近12个月）
    monthly = defaultdict(lambda: defaultdict(int))
    for r in records:
        key = r.date.strftime("%Y-%m")
        t = safe_enum_val(r.type)
        monthly[key][t] += 1

    all_months = sorted(monthly.keys())[-12:] if monthly else []
    monthly_trend = []
    for m in all_months:
        for t, c in monthly[m].items():
            monthly_trend.append(MonthlyStat(month=m, count=c, type=t))

    # 雷达图维度（来自共享评分模块）
    raw_radar = get_radar_dimensions(db, sid, current_user)
    radar = [RadarDimension(**d) for d in raw_radar]
    n_records = len(records)
    n_skills = len(skills)
    total_score = calc_radar_score(db, sid, current_user)

    # GPA学期趋势
    semester_gpa = defaultdict(list)
    for g in grades:
        semester_gpa[g.semester].append(g.gpa)
    gpa_trend = []
    for sem in sorted(semester_gpa.keys()):
        avg = round(sum(semester_gpa[sem]) / len(semester_gpa[sem]), 2)
        gpa_trend.append(GpaPoint(semester=sem, gpa=avg))

    return GrowthProfileOut(
        total_score=total_score,
        radar=radar,
        stats_by_type=stats_by_type,
        monthly_trend=monthly_trend,
        skills=skills,
        interests=interests,
        skill_items=tags["skills"],
        interest_items=tags["interests"],
        total_records=n_records,
        total_skills=n_skills,
        gpa_trend=gpa_trend,
    )


@router.get("/records", response_model=list[GrowthRecordOut])
def list_records(
    student_id: int | None = None,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user)
):
    query = db.query(GrowthRecord)
    
    # 数据隔离
    if current_user.role == UserRole.ADMIN:
        pass  # 管理员可查看所有
    else:
        # 学生只能查看自己的数据
        query = query.filter(GrowthRecord.student_id == current_user.id)
    
    # 如果指定了student_id，进一步检查权限
    if student_id:
        if current_user.role == UserRole.STUDENT and student_id != current_user.id:
            raise HTTPException(status_code=403, detail="无权访问其他学生的数据")
        query = query.filter(GrowthRecord.student_id == student_id)
    
    return query.order_by(GrowthRecord.date.desc()).all()


@router.post("/records", response_model=GrowthRecordOut)
def create_record(req: GrowthRecordCreate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    # 学生只能为自己创建记录
    if current_user.role == UserRole.STUDENT:
        student_id = current_user.id
    else:
        # 管理员必须提供 student_id
        if req.student_id is None:
            raise HTTPException(status_code=400, detail="管理员必须提供 student_id")
        student_id = req.student_id
    
    record_data = req.model_dump()
    record_data.pop('student_id', None)  # 移除student_id避免重复
    record = GrowthRecord(student_id=student_id, **record_data)
    db.add(record)
    db.commit()
    db.refresh(record)
    return record


@router.put("/records/{record_id}", response_model=GrowthRecordOut)
def update_record(
    record_id: int,
    req: GrowthRecordUpdate,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """编辑成长记录：学生本人或管理员，字段可部分更新。"""
    record = db.query(GrowthRecord).filter(GrowthRecord.id == record_id).first()
    if not record:
        raise HTTPException(status_code=404, detail="记录不存在")
    if current_user.role != UserRole.ADMIN and record.student_id != current_user.id:
        raise HTTPException(status_code=403, detail="无权编辑其他学生的记录")
    data = req.model_dump(exclude_unset=True)
    data.pop("student_id", None)

    # 类型切换时先清空旧类型的专有字段，避免“荣誉”改“竞赛”后残留 honor_level
    if data.get("type") and data["type"] != record.type:
        for field in (
            "honor_level", "organizer", "competition_level",
            "practice_type", "practice_certificate",
            "paper_type", "paper_name", "first_author", "second_author", "third_author",
            "achievement_type", "achievement_name",
        ):
            setattr(record, field, None)

    for k, v in data.items():
        setattr(record, k, v)
    db.commit()
    db.refresh(record)
    return record


@router.delete("/records/{record_id}")
def delete_record(record_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    record = db.query(GrowthRecord).filter(GrowthRecord.id == record_id).first()
    if not record:
        raise HTTPException(status_code=404, detail="记录不存在")
    
    # 数据隔离检查
    if current_user.role == UserRole.STUDENT and record.student_id != current_user.id:
        raise HTTPException(status_code=403, detail="无权删除其他学生的记录")
    
    db.delete(record)
    db.commit()
    return {"message": "deleted"}


# ---- Project Showcase ----

# 一个项目最多 6 张图：再多作品集里也翻不完，且首张是封面
MAX_PROJECT_IMAGES = 6


@router.get("/projects", response_model=list[StudentProjectOut])
def list_projects(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    return db.query(StudentProject).filter(
        StudentProject.student_id == current_user.id
    ).order_by(StudentProject.start_date.desc()).all()


@router.get("/users/{user_id}/projects", response_model=list[StudentProjectOut])
def list_user_projects(
    user_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """他人主页「项目经历」：只读，与学生自己的作品集同一份数据。

    个人主页浮层（UserHomepage）要按个人中心那种「图片卡片」展示，
    但 /projects 只返回本人；这里补一个按 user_id 读取的只读端点。
    管理员 / 教师没有作品集，返回空数组即可，不报错。
    """
    target = db.query(User).filter(User.id == user_id).first()
    if not target:
        raise HTTPException(status_code=404, detail="用户不存在")
    return db.query(StudentProject).filter(
        StudentProject.student_id == user_id
    ).order_by(StudentProject.start_date.desc()).all()


def _pack_project_data(req: StudentProjectCreate) -> dict:
    """把请求体拍平成入库字段：images 数组 → JSON 字符串，cover_url 是派生态不落库。"""
    data = req.model_dump()
    data.pop("cover_url", None)
    images = data.get("images")
    if images is not None:
        data["images"] = json.dumps([u for u in images if u][:MAX_PROJECT_IMAGES], ensure_ascii=False) if images else None
    data["start_date"] = _parse_date(data["start_date"])
    data["end_date"] = _parse_date(data.get("end_date"))
    return data


@router.post("/projects", response_model=StudentProjectOut)
def create_project(req: StudentProjectCreate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    data = _pack_project_data(req)
    project = StudentProject(student_id=current_user.id, **data)
    db.add(project)
    db.commit()
    db.refresh(project)
    return project


@router.put("/projects/{project_id}", response_model=StudentProjectOut)
def update_project(project_id: int, req: StudentProjectCreate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    project = db.query(StudentProject).filter(
        StudentProject.id == project_id, StudentProject.student_id == current_user.id
    ).first()
    if not project:
        raise HTTPException(status_code=404, detail="项目不存在")
    data = _pack_project_data(req)
    for k, v in data.items():
        setattr(project, k, v)
    db.commit()
    db.refresh(project)
    return project


@router.delete("/projects/{project_id}")
def delete_project(project_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    project = db.query(StudentProject).filter(
        StudentProject.id == project_id, StudentProject.student_id == current_user.id
    ).first()
    if not project:
        raise HTTPException(status_code=404, detail="项目不存在")
    db.delete(project)
    db.commit()
    return {"message": "deleted"}


@router.put("/skills")
def update_skills(data: SkillsUpdate, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    current = user.skills_json or {"skills": [], "interests": []}
    current["skills"] = [{"name": s, "context": ""} for s in data.skills]
    current["interests"] = data.interests
    user.skills_json = current
    db.commit()
    return user.skills_json


@router.get("/plan-overview")
def plan_overview(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    """成长规划聚合：基本信息 + 目标 + 计划完成率 + 打卡 + 雷达 + 画像摘要。

    学生成长页/个人中心只调这一个接口，避免前端并发拼装多个列表。
    """
    if user.role != UserRole.STUDENT:
        raise HTTPException(status_code=403, detail="仅学生可查看成长规划总览")

    from app.models.plan import GrowthGoal, PlanCheckin, PlanTask, StudyPlan
    from app.services.student_profile_engine import ensure_initial_profile, get_latest_profile

    goals = db.query(GrowthGoal).filter(GrowthGoal.student_id == user.id).all()
    plans = db.query(StudyPlan).filter(StudyPlan.student_id == user.id).all()
    plan_ids = [p.id for p in plans]
    tasks = db.query(PlanTask).filter(PlanTask.plan_id.in_(plan_ids)).all() if plan_ids else []
    checkins = db.query(PlanCheckin).filter(PlanCheckin.student_id == user.id).all()
    today = date.today()

    task_total = len(tasks)
    task_done = sum(1 for t in tasks if safe_enum_val(t.status) == "done")
    task_overdue = sum(
        1 for t in tasks
        if t.due_date and t.due_date < today and safe_enum_val(t.status) != "done"
    )
    profile = get_latest_profile(db, user.id) or ensure_initial_profile(db, user.id)
    skills = (user.skills_json or {}).get("skills", [])
    interests = (user.skills_json or {}).get("interests", [])
    recent = (
        db.query(GrowthRecord)
        .filter(GrowthRecord.student_id == user.id)
        .order_by(GrowthRecord.date.desc())
        .limit(5)
        .all()
    )

    return {
        "basic": {
            "name": user.name,
            "username": user.username,
            "college": user.college,
            "department": user.department,
            "major_id": user.major_id,
            "grade": user.grade,
            "education": user.education,
            "class_name": user.class_name,
        },
        "goals": [
            {
                "id": g.id,
                "title": g.title,
                "goal_type": g.goal_type,
                "horizon": getattr(g, "horizon", "long"),
                "progress": g.progress,
                "status": safe_enum_val(g.status),
                "target_date": str(g.target_date) if g.target_date else None,
            }
            for g in goals
        ],
        "plans": {
            "total": len(plans),
            "active": sum(1 for p in plans if safe_enum_val(p.status) == "active"),
            "completed": sum(1 for p in plans if safe_enum_val(p.status) == "completed"),
            "items": [
                {"id": p.id, "title": p.title, "stage": p.stage, "status": safe_enum_val(p.status)}
                for p in plans[:6]
            ],
        },
        "tasks": {
            "total": task_total,
            "done": task_done,
            "overdue": task_overdue,
            "done_rate": round(task_done / task_total * 100, 1) if task_total else 0,
        },
        "checkins": {
            "days": len({c.check_date for c in checkins}),
            "minutes": sum(c.minutes or 0 for c in checkins),
        },
        "radar": get_radar_dimensions(db, user.id),
        "skills": [s.get("name") if isinstance(s, dict) else s for s in skills],
        "interests": interests,
        "profile": None if not profile else {
            "snapshot_date": str(profile.snapshot_date),
            "academic_score": profile.academic_score,
            "psychological_risk": profile.psychological_risk,
            "engagement_score": profile.engagement_score,
            "growth_score": profile.growth_score,
            "overall_risk": profile.overall_risk,
            "key_insights": profile.key_insights or [],
        },
        "recent_records": [
            {"id": r.id, "title": r.title, "type": safe_enum_val(r.type), "date": str(r.date)}
            for r in recent
        ],
    }
