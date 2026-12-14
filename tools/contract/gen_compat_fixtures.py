"""生成 Python ↔ Java 认证/加解密互通测试夹具（不入库，写到 target/test-fixtures）。

用法（在 backend 目录或仓库根）：
    <python> tools/contract/gen_compat_fixtures.py
夹具内容：
  - python-jose 签发、与 Java 相同 claim 结构的 access token
  - cryptography.Fernet 用 SECRET_KEY 加密的 enc:v1: 密文
  - bcrypt 生成的 $2b$ 散列
"""
from __future__ import annotations

import base64
import hashlib
import json
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BACKEND = ROOT / "backend"
OUT = ROOT / "backend-java" / "campus-server" / "target" / "test-fixtures" / "compat.json"

sys.path.insert(0, str(BACKEND))


def load_env():
    env = {}
    for line in (BACKEND / ".env").read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and "=" in line and not line.startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip().strip('"').strip("'")
    return env


def main():
    from jose import jwt
    import bcrypt
    from cryptography.fernet import Fernet

    env = load_env()
    secret = env["SECRET_KEY"]
    algorithm = env.get("ALGORITHM", "HS256") or "HS256"

    payload = {
        "sub": "1",
        "role": "student",
        "ph": "abcdefgh",
        "jti": "0123456789abcdef0123456789abcdef",
        "exp": datetime.now(timezone.utc) + timedelta(days=30),
    }
    token = jwt.encode(payload, secret, algorithm=algorithm)

    fernet_key = base64.urlsafe_b64encode(hashlib.sha256(secret.encode()).digest())
    fernet = Fernet(fernet_key)
    plaintext = "hello-秘密-campus"
    fernet_token = "enc:v1:" + fernet.encrypt(plaintext.encode()).decode()

    bcrypt_plain = "Campus@2026"
    bcrypt_hash = bcrypt.hashpw(bcrypt_plain.encode(), bcrypt.gensalt(rounds=10)).decode()

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(
        json.dumps(
            {
                "jwt": token,
                "fernet_token": fernet_token,
                "fernet_plaintext": plaintext,
                "bcrypt_plain": bcrypt_plain,
                "bcrypt_hash": bcrypt_hash,
            },
            ensure_ascii=False,
            indent=1,
        ),
        encoding="utf-8",
    )
    print("fixtures written:", OUT)
    print("bcrypt prefix:", bcrypt_hash[:4], "fernet prefix:", fernet_token[:10])


if __name__ == "__main__":
    main()
