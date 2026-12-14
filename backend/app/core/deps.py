from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPBearer, HTTPAuthorizationCredentials
from sqlalchemy.orm import Session
from datetime import datetime, timedelta

from app.core.database import get_db
from app.core.security import decode_access_token, is_token_revoked
from app.models.user import User, UserRole
from app.services.plan_streak import ensure_daily_presence

# auto_error=False：允许同时支持 Authorization 头与 httpOnly Cookie 两种凭据通道
bearer_scheme = HTTPBearer(auto_error=False)

# httpOnly Cookie 名（登录时由 /api/auth/login 写入）
AUTH_COOKIE_NAME = "campus_token"


def _read_token(request: Request) -> str | None:
    """从 Authorization 头（优先）或 httpOnly Cookie 中提取 token。"""
    auth = request.headers.get("Authorization", "")
    if auth.startswith("Bearer "):
        return auth[len("Bearer "):]
    return request.cookies.get(AUTH_COOKIE_NAME)


def get_current_user(
    request: Request,
    credentials: HTTPAuthorizationCredentials | None = Depends(bearer_scheme),
    db: Session = Depends(get_db),
) -> User:
    token = None
    if credentials is not None:
        token = credentials.credentials
    if not token:
        token = _read_token(request)
    if not token:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="未登录或登录已失效")

    payload = decode_access_token(token)
    if not payload:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="无效 token")
    if is_token_revoked(token):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="登录已失效，请重新登录")

    user_id = payload.get("sub")
    if not user_id:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="无效 token")
    user = db.query(User).filter(User.id == int(user_id)).first()
    if not user:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="用户不存在")
    if not getattr(user, "is_active", True):
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="账号已被禁用，请联系管理员")
    # 活跃时间节流写库：5 分钟内重复请求不更新，避免每个 API 都写一次；
    # 跨天后第一次请求无条件触发，保证「上线即打卡」不因 5 分钟窗口漏掉。
    now = datetime.utcnow()
    last = getattr(user, "last_active_at", None)
    stale = not last or now - last > timedelta(minutes=5)
    # users.last_active_at 存 naive UTC，出勤按 Asia/Shanghai 本地日
    today_local = (now + timedelta(hours=8)).date()
    last_local = (last + timedelta(hours=8)).date() if last else None
    if stale or last_local != today_local:
        # 每天第一次上线即算打卡：独立出勤表，0 分钟、不关联计划（任务打卡照旧）
        ensure_daily_presence(db, user)
        user.last_active_at = now
        db.commit()
    # 校验密码是否已变更（密码修改后旧 Token 失效）
    if payload.get("ph") and not user.password_hash.startswith(payload["ph"]):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="密码已修改，请重新登录")
    # 附带原始 token，供登出等接口撤销使用
    request.state.auth_token = token
    return user


def get_optional_user(
    request: Request,
    credentials: HTTPAuthorizationCredentials | None = Depends(bearer_scheme),
    db: Session = Depends(get_db),
) -> User | None:
    """可选认证：能解析出有效用户则返回，否则返回 None（不抛 401）。

    用于公开但对登录用户做区分的资源（如品牌素材：登录页未登录也要能展示）。
    """
    token = credentials.credentials if credentials is not None else None
    if not token:
        token = _read_token(request)
    if not token:
        return None
    payload = decode_access_token(token)
    if not payload or is_token_revoked(token):
        return None
    user_id = payload.get("sub")
    if not user_id:
        return None
    return db.query(User).filter(User.id == int(user_id)).first()


def require_role(*roles: UserRole):
    """创建角色检查依赖"""
    def role_checker(current_user: User = Depends(get_current_user)) -> User:
        if current_user.role not in roles:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="权限不足"
            )
        return current_user
    return role_checker