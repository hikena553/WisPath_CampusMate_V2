import io
import re
from sqlalchemy.orm import Session
from openpyxl import Workbook, load_workbook

from app.models.user import User, UserRole
from app.models.academic import ClassGroup, Major, College
from app.core.security import hash_password


DEFAULT_PASSWORD = "123456"

# 学号/工号格式：纯数字或字母数字组合，4-20位
USERNAME_PATTERN = re.compile(r'^[A-Za-z0-9]{4,20}$')
# 手机号格式：11位数字
PHONE_PATTERN = re.compile(r'^1[3-9]\d{9}$')
# QQ 号格式：5-12位数字
QQ_PATTERN = re.compile(r'^[0-9]{5,12}$')


def validate_username(username: str) -> str | None:
    """校验用户名格式，返回错误信息或 None"""
    if not username:
        return "学号/工号不能为空"
    if not USERNAME_PATTERN.match(username):
        return f"学号/工号格式无效: '{username}'（应为4-20位字母或数字）"
    return None


def validate_name(name: str) -> str | None:
    """校验姓名格式"""
    if not name:
        return "姓名不能为空"
    if len(name) > 50:
        return f"姓名过长: '{name}'（最多50个字符）"
    return None


def validate_phone(phone: str | None) -> str | None:
    """校验手机号格式"""
    if phone and not PHONE_PATTERN.match(phone):
        return f"手机号格式无效: '{phone}'（应为11位有效手机号）"
    return None


def validate_qq(qq: str | None) -> str | None:
    """校验 QQ 号：一键登录依赖该字段，格式错误直接拦在导入阶段"""
    if qq and not QQ_PATTERN.match(qq):
        return f"QQ 号格式无效: '{qq}'（应为5-12位数字）"
    return None


def validate_initial_password(password: str | None) -> str | None:
    """校验爬取到的初始密码；留空则回落到默认密码 123456"""
    if password and len(password) < 6:
        return "初始密码至少 6 位"
    return None


def _cell_text(value) -> str | None:
    """读取可选列：兼容 Excel 把纯数字密码写成 int/float 的情况"""
    if value is None or value == "":
        return None
    if isinstance(value, float) and value.is_integer():
        value = int(value)
    return str(value).strip() or None


def validate_age(age: int | None, row_num: int) -> tuple[int | None, str | None]:
    """校验年龄，返回 (处理后的年龄, 错误信息)"""
    if age is None:
        return None, None
    if not isinstance(age, (int, float)):
        try:
            age = int(age)
        except (ValueError, TypeError):
            return None, f"年龄格式无效: '{age}'"
    age = int(age)
    if age < 1 or age > 150:
        return None, f"年龄超出合理范围: {age}（应为1-150）"
    return age, None


def export_users(db: Session, role: UserRole) -> bytes:
    wb = Workbook()
    ws = wb.active
    ws.title = "用户数据"

    if role == UserRole.STUDENT:
        headers = ["学号", "姓名", "学院", "班级", "性别", "年龄", "联系电话", "籍贯", "QQ"]
        ws.append(headers)
        users = db.query(User).filter(User.role == UserRole.STUDENT).all()
        for u in users:
            ws.append([
                u.username,
                u.name,
                u.college or "",
                u.class_name or "",
                u.gender or "",
                u.age or "",
                u.phone or "",
                u.hometown or "",
                u.qq or "",
            ])
    buffer = io.BytesIO()
    wb.save(buffer)
    buffer.seek(0)
    return buffer.getvalue()


def import_users(db: Session, role: UserRole, file_content: bytes) -> dict:
    """导入用户数据，支持去重、格式校验和数据清洗"""
    wb = load_workbook(io.BytesIO(file_content))
    ws = wb.active

    rows = list(ws.iter_rows(min_row=2, values_only=True))
    if not rows:
        return {"total": 0, "created": 0, "skipped": 0, "errors": []}

    created = 0
    skipped = 0
    errors = []

    # 预加载已有用户名，用于批量去重（避免逐行查库）
    existing_usernames = {
        u.username for u in db.query(User.username).filter(User.role == role).all()
    }
    # 文件内去重：同一文件中可能出现重复用户名
    file_usernames_seen: set[str] = set()

    # 班级字典：支持「学院 + 班级名」精确匹配，以及班级名唯一时回退匹配
    class_map: dict[tuple[str, str], tuple[ClassGroup, Major, College]] = {}
    class_by_name: dict[str, tuple[ClassGroup, Major, College]] = {}
    if role == UserRole.STUDENT:
        for cg, major, college_obj in (
            db.query(ClassGroup, Major, College)
            .join(Major, Major.id == ClassGroup.major_id)
            .join(College, College.id == Major.college_id)
            .all()
        ):
            item = (cg, major, college_obj)
            class_map[(college_obj.name, cg.name)] = item
            class_by_name.setdefault(cg.name, item)

    for i, row in enumerate(rows, start=2):
        try:
            if role == UserRole.STUDENT:
                if len(row) < 2:
                    errors.append(f"第{i}行: 数据不完整（至少需要学号和姓名）")
                    continue
                username = str(row[0]).strip() if row[0] else ""
                name = str(row[1]).strip() if row[1] else ""
                college = str(row[2]).strip() if len(row) > 2 and row[2] else None
                class_name = str(row[3]).strip() if len(row) > 3 and row[3] else None
                gender = str(row[4]).strip() if len(row) > 4 and row[4] else None
                age = row[5] if len(row) > 5 and row[5] else None
                phone = str(row[6]).strip() if len(row) > 6 and row[6] else None
                hometown = str(row[7]).strip() if len(row) > 7 and row[7] else None
                qq = str(row[8]).strip() if len(row) > 8 and row[8] else None
                initial_password = _cell_text(row[9]) if len(row) > 9 else None
            else:
                if len(row) < 2:
                    errors.append(f"第{i}行: 数据不完整（至少需要工号和姓名）")
                    continue
                username = str(row[0]).strip() if row[0] else ""
                name = str(row[1]).strip() if row[1] else ""
                college = str(row[2]).strip() if len(row) > 2 and row[2] else None
                gender = str(row[3]).strip() if len(row) > 3 and row[3] else None
                age = row[4] if len(row) > 4 and row[4] else None
                title = str(row[5]).strip() if len(row) > 5 and row[5] else None
                department = str(row[6]).strip() if len(row) > 6 and row[6] else None
                phone = str(row[7]).strip() if len(row) > 7 and row[7] else None
                qq = str(row[8]).strip() if len(row) > 8 and row[8] else None
                initial_password = _cell_text(row[9]) if len(row) > 9 else None

            # ====== 格式校验 ======
            err = validate_username(username)
            if err:
                errors.append(f"第{i}行: {err}")
                continue

            err = validate_name(name)
            if err:
                errors.append(f"第{i}行: {err}")
                continue

            err = validate_phone(phone)
            if err:
                errors.append(f"第{i}行: {err}")
                continue

            err = validate_qq(qq)
            if err:
                errors.append(f"第{i}行: {err}")
                continue

            err = validate_initial_password(initial_password)
            if err:
                errors.append(f"第{i}行: {err}")
                continue

            age, err = validate_age(age, i)
            if err:
                errors.append(f"第{i}行: {err}")
                continue

            # ====== 去重检查 ======
            if username in existing_usernames:
                skipped += 1
                continue
            if username in file_usernames_seen:
                errors.append(f"第{i}行: 文件内重复学号/工号 '{username}'，已跳过")
                continue

            # ====== 数据清洗 ======
            # 清除空白符
            name = re.sub(r'\s+', '', name)
            if college:
                college = college.strip()
            if class_name:
                class_name = class_name.strip()
            if gender and gender not in ("男", "女"):
                errors.append(f"第{i}行: 性别值无效: '{gender}'（应为'男'或'女'）")
                continue
            if phone:
                phone = phone.strip()

            file_usernames_seen.add(username)

            user = User(
                username=username,
                password_hash=hash_password(initial_password or DEFAULT_PASSWORD),
                name=name,
                role=role,
                college=college,
                gender=gender,
                age=age,
                phone=phone,
                qq=qq,
            )

            if role == UserRole.STUDENT:
                user.hometown = hometown
                user.class_name = class_name
                matched = class_map.get((college or "", class_name or "")) or (
                    class_by_name.get(class_name or "") if class_name else None
                )
                if matched:
                    cg, major, college_obj = matched
                    user.class_group_id = cg.id
                    user.major_id = cg.major_id
                    user.department = major.name
                    user.grade = str(cg.grade)
                    user.college = college_obj.name
                elif class_name:
                    errors.append(
                        f"第{i}行: 班级「{class_name}」未匹配到组织架构，已保留班级名，请后续手动关联"
                    )
            else:
                user.title = title
                user.department = department

            db.add(user)
            existing_usernames.add(username)
            created += 1

        except Exception as e:
            errors.append(f"第{i}行: 处理异常 - {str(e)}")

    db.commit()

    return {
        "total": len(rows),
        "created": created,
        "skipped": skipped,
        "errors": errors,
    }
