"""从 Python 模型 + MySQL 信息模式生成 Java entity 与 mapper。

- 表名→类名来自 backend/app/models/*.py（__tablename__ = ...）
- 列类型来自线上 MySQL information_schema（连接串从 backend/.env 读取）
- 按模型文件归属到业务模块包：com.mian02.campus.module.<module>.entity / .mapper
- 同时输出 docs/java/数据库映射.md

用法：
    <python> tools/contract/gen_entities.py
"""
from __future__ import annotations

import ast
import json
import re
from collections import defaultdict
from pathlib import Path

import pymysql

ROOT = Path(__file__).resolve().parents[2]
MODELS_DIR = ROOT / "backend" / "app" / "models"
JAVA_ROOT = ROOT / "backend-java" / "campus-server" / "src" / "main" / "java" / "com" / "mian02" / "campus" / "module"
DOC = ROOT / "docs" / "java" / "数据库映射.md"

# 模型文件 -> Java 业务模块
FILE_MODULE = {
    "academic.py": "academic",
    "academic_warning.py": "academic",
    "curriculum.py": "academic",
    "retake.py": "academic",
    "teaching.py": "academic",
    "admin_audit.py": "system",
    "rate_limit.py": "system",
    "setting.py": "system",
    "teacher_portfolio.py": "system",
    "agent.py": "ai",
    "agent_audit.py": "ai",
    "mentor.py": "ai",
    "announcement.py": "content",
    "campus.py": "content",
    "campus_social.py": "content",
    "feed.py": "content",
    "feedback.py": "content",
    "lost_found.py": "content",
    "media.py": "content",
    "approval.py": "service",
    "help_request.py": "service",
    "leave.py": "service",
    "peer_survey.py": "service",
    "schedule_change.py": "service",
    "service.py": "service",
    "teacher_task.py": "service",
    "badge.py": "growth",
    "certificate.py": "growth",
    "growth.py": "growth",
    "portfolio.py": "growth",
    "care_center.py": "care",
    "care_record.py": "care",
    "crisis.py": "care",
    "emotion.py": "care",
    "guardian.py": "care",
    "proactive.py": "care",
    "community.py": "community",
    "social.py": "community",
    "conversation.py": "message",
    "group.py": "message",
    "message.py": "message",
    "notification.py": "message",
    "document.py": "knowledge",
    "knowledge.py": "knowledge",
    "external_platform.py": "plan",
    "learning_event.py": "plan",
    "plan.py": "plan",
    "study_session.py": "plan",
    "favorite.py": "resource",
    "material.py": "resource",
    "study_resource.py": "resource",
    "password_reset.py": "auth",
    "sms.py": "auth",
    "profile.py": "user",
    "career.py": "career",
    "user.py": "user",
}


def parse_models():
    """返回 {table: (Class, module_file)}"""
    table_to_class = {}
    for path in sorted(MODELS_DIR.glob("*.py")):
        tree = ast.parse(path.read_text(encoding="utf-8"))
        for node in tree.body:
            if not isinstance(node, ast.ClassDef):
                continue
            tablename = None
            for stmt in node.body:
                if isinstance(stmt, ast.Assign):
                    for target in stmt.targets:
                        if isinstance(target, ast.Name) and target.id == "__tablename__":
                            if isinstance(stmt.value, ast.Constant) and isinstance(stmt.value.value, str):
                                tablename = stmt.value.value
            if tablename:
                table_to_class[tablename] = (node.name, path.name)
    return table_to_class


def load_env():
    env = {}
    env_file = ROOT / "backend" / ".env"
    for line in env_file.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        env[k.strip()] = v.strip().strip('"').strip("'")
    return env


def mysql_connect(env):
    url = env.get("DATABASE_URL") or env.get("MIGRATION_DATABASE_URL", "")
    m = re.match(r"mysql\+pymysql://([^:]+):([^@]+)@([^:/]+):(\d+)/([^?]+)", url)
    if not m:
        raise SystemExit("无法解析 backend/.env 的 DATABASE_URL")
    user, pwd, host, port, db = m.groups()
    return pymysql.connect(host=host, port=int(port), user=user, password=pwd, database=db, charset="utf8mb4")


def java_type(col):
    dt = (col["DATA_TYPE"] or "").lower()
    ct = (col["COLUMN_TYPE"] or "").lower()
    if dt == "bigint":
        return "Long"
    if dt in ("int", "mediumint", "smallint", "year"):
        return "Integer"
    if dt == "tinyint":
        if ct.startswith("tinyint(1)"):
            return "Boolean"
        return "Integer"
    if dt in ("decimal", "numeric"):
        return "BigDecimal"
    if dt == "float":
        return "Float"
    if dt == "double":
        return "Double"
    if dt == "date":
        return "LocalDate"
    if dt in ("datetime", "timestamp"):
        return "LocalDateTime"
    if dt == "time":
        return "LocalTime"
    if dt in ("blob", "tinyblob", "mediumblob", "longblob", "binary", "varbinary"):
        return "byte[]"
    if dt == "bit":
        return "Boolean" if ct == "bit(1)" else "byte[]"
    # varchar/char/text/json/enum/set 统一按 String，service 层按需解析
    return "String"


def camel(snake: str) -> str:
    parts = snake.split("_")
    return parts[0] + "".join(p[:1].upper() + p[1:] for p in parts[1:])


def clean_comment(text: str | None) -> str:
    if not text:
        return ""
    s = re.sub(r"\s+", " ", text).replace("*/", "* /").strip()
    return s


def needs_import(t: str) -> list[str]:
    imports = []
    if t == "BigDecimal":
        imports.append("java.math.BigDecimal")
    if t in ("LocalDateTime", "LocalDate", "LocalTime"):
        imports.append("java.time." + t)
    return imports


def generate():
    table_to_class = parse_models()
    print("models tables:", len(table_to_class))
    env = load_env()
    conn = mysql_connect(env)
    cur = conn.cursor(pymysql.cursors.DictCursor)
    cur.execute("SELECT WORD FROM information_schema.KEYWORDS WHERE RESERVED = 1")
    reserved_words = {r["WORD"].upper() for r in cur.fetchall()}

    def qi(name: str) -> str:
        """MySQL 保留字加反引号（如 system_settings.key、groups 表）"""
        return f"`{name}`" if name.upper() in reserved_words else name

    cur.execute(
        """SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, COLUMN_TYPE, IS_NULLABLE, COLUMN_KEY,
                  EXTRA, COLUMN_DEFAULT, COLUMN_COMMENT, ORDINAL_POSITION
           FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA = %s ORDER BY TABLE_NAME, ORDINAL_POSITION""",
        (env.get("MYSQL_DATABASE", "smart_campus"),),
    )
    cols = defaultdict(list)
    for row in cur.fetchall():
        cols[row["TABLE_NAME"]].append(row)
    cur.execute(
        "SELECT TABLE_NAME, TABLE_COMMENT FROM information_schema.TABLES WHERE TABLE_SCHEMA=%s",
        (env.get("MYSQL_DATABASE", "smart_campus"),),
    )
    table_comments = {r["TABLE_NAME"]: r["TABLE_COMMENT"] for r in cur.fetchall()}
    conn.close()

    missing_in_db = [t for t in table_to_class if t not in cols]
    missing_in_models = [t for t in cols if t not in table_to_class]
    print("model tables missing in db:", missing_in_db)
    print("db tables not in models:", len(missing_in_models))

    doc_rows = []
    count = 0
    for table, (cls, filename) in sorted(table_to_class.items(), key=lambda kv: kv[1][1]):
        if table not in cols:
            continue
        module = FILE_MODULE.get(filename)
        if module is None:
            print("!! unmapped model file", filename, "-> fallback system")
            module = "system"
        module_dir = JAVA_ROOT / module
        entity_pkg = f"com.mian02.campus.module.{module}.entity"
        mapper_pkg = f"com.mian02.campus.module.{module}.mapper"
        entity_dir = module_dir / "entity"
        mapper_dir = module_dir / "mapper"
        entity_dir.mkdir(parents=True, exist_ok=True)
        mapper_dir.mkdir(parents=True, exist_ok=True)

        table_columns = cols[table]
        pk = next((c for c in table_columns if c["COLUMN_KEY"] == "PRI"), None)
        imports = set()
        fields = []
        for c in table_columns:
            jt = java_type(c)
            for imp in needs_import(jt):
                imports.add(imp)
            fname = camel(c["COLUMN_NAME"])
            if fname in ("class", "default", "package", "interface", "enum", "public", "private", "static", "final", "native", "synchronized", "abstract", "strictfp", "transient", "volatile", "assert", "boolean", "byte", "char", "double", "float", "int", "long", "short", "void", "this", "super"):
                fname = fname + "Field"
            comment = clean_comment(c["COLUMN_COMMENT"])
            doc = f"    /** {comment} */\n" if comment else ""
            if c is pk:
                id_type = "IdType.AUTO" if "auto_increment" in (c["EXTRA"] or "").lower() else "IdType.INPUT"
                fields.append(
                    f'{doc}    @TableId(value = "{qi(c["COLUMN_NAME"])}", type = {id_type})\n    private {jt} {fname};'
                )
            else:
                fill = None
                if c["COLUMN_NAME"] == "created_at":
                    fill = "FieldFill.INSERT"
                elif c["COLUMN_NAME"] == "updated_at":
                    fill = "FieldFill.INSERT_UPDATE"
                if fill:
                    fields.append(
                        f'{doc}    @TableField(value = "{qi(c["COLUMN_NAME"])}", fill = {fill})\n    private {jt} {fname};'
                    )
                else:
                    fields.append(
                        f'{doc}    @TableField("{qi(c["COLUMN_NAME"])}")\n    private {jt} {fname};{"" if c["IS_NULLABLE"] == "YES" else ""}'
                    )

        tcomment = clean_comment(table_comments.get(table, ""))
        header = (
            "// @generated by tools/contract/gen_entities.py — 可手改，改后不再覆写\n"
            f"package {entity_pkg};\n\n"
            "import com.baomidou.mybatisplus.annotation.FieldFill;\n"
            "import com.baomidou.mybatisplus.annotation.IdType;\n"
            "import com.baomidou.mybatisplus.annotation.TableField;\n"
            "import com.baomidou.mybatisplus.annotation.TableId;\n"
            "import com.baomidou.mybatisplus.annotation.TableName;\n"
            "import lombok.Data;\n"
        )
        for imp in sorted(imports):
            header += f"import {imp};\n"
        header += (
            f"\n/** {tcomment or (cls + ' 表')}（来源：backend/app/models/{filename}） */\n"
            "@Data\n"
            f'@TableName("{qi(table)}")\n'
            f"public class {cls} {{\n\n"
            + "\n\n".join(fields)
            + "\n}\n"
        )
        entity_file = entity_dir / f"{cls}.java"
        if not entity_file.exists():
            entity_file.write_text(header, encoding="utf-8")

        mapper_src = (
            "// @generated by tools/contract/gen_entities.py\n"
            f"package {mapper_pkg};\n\n"
            "import com.baomidou.mybatisplus.core.mapper.BaseMapper;\n"
            f"import {entity_pkg}.{cls};\n"
            "import org.apache.ibatis.annotations.Mapper;\n\n"
            "@Mapper\n"
            f"public interface {cls}Mapper extends BaseMapper<{cls}> {{\n}}\n"
        )
        mapper_file = mapper_dir / f"{cls}Mapper.java"
        if not mapper_file.exists():
            mapper_file.write_text(mapper_src, encoding="utf-8")

        doc_rows.append((module, table, cls, filename, len(table_columns), tcomment))
        count += 1

    # 文档
    lines = [
        "# 数据库映射（111 表 → Java 模块/实体）\n",
        "> 由 `tools/contract/gen_entities.py` 自动生成。MySQL 仍是唯一业务库；Java 只做映射不改表结构。\n",
        f"- 模型表数：{len(table_to_class)}；已生成实体：{count}",
        f"- 模型有、库中无：{missing_in_db or '无'}",
        f"- 库中有、模型无（历史/归档表，不生成）：{len(missing_in_models)} 张\n",
        "| 模块 | 表名 | 实体类 | 来源模型 | 列数 | 表注释 |",
        "|---|---|---|---|---:|---|",
    ]
    for module, table, cls, filename, n, comment in sorted(doc_rows):
        lines.append(f"| {module} | `{table}` | `{cls}` | {filename} | {n} | {comment} |")
    DOC.parent.mkdir(parents=True, exist_ok=True)
    DOC.write_text("\n".join(lines) + "\n", encoding="utf-8")
    # 机器可读索引，供路由/文档脚本使用
    (ROOT / "contract" / "table-entity-map.json").write_text(
        json.dumps(
            [
                {"module": m, "table": t, "entity": c, "model": f, "columns": n}
                for m, t, c, f, n, _ in sorted(doc_rows)
            ],
            ensure_ascii=False,
            indent=1,
        ),
        encoding="utf-8",
    )
    print("generated entities:", count)
    print("written", DOC)


if __name__ == "__main__":
    generate()
