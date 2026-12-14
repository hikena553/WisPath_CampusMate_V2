"""反验：Java 生成的 Fernet 密文与 JWT，Python 能否解开/验签。

前置：先运行 mvn test（CompatibilityTest 会写出 java-fernet.txt / java-jwt.txt）
"""
from __future__ import annotations

import base64
import hashlib
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BACKEND = ROOT / "backend"
FIX = ROOT / "backend-java" / "campus-server" / "target" / "test-fixtures"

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
    from cryptography.fernet import Fernet

    env = load_env()
    secret = env["SECRET_KEY"]
    algorithm = env.get("ALGORITHM", "HS256") or "HS256"

    fernet_file = FIX / "java-fernet.txt"
    jwt_file = FIX / "java-jwt.txt"
    if not fernet_file.exists() or not jwt_file.exists():
        raise SystemExit("缺少 java-fernet.txt / java-jwt.txt，请先运行 mvn test")

    key = base64.urlsafe_b64encode(hashlib.sha256(secret.encode()).digest())
    enc = fernet_file.read_text(encoding="utf-8").strip()
    assert enc.startswith("enc:v1:"), enc[:10]
    plain = Fernet(key).decrypt(enc[len("enc:v1:"):].encode()).decode()
    print("python decrypt(java fernet) =", plain)

    token = jwt_file.read_text(encoding="utf-8").strip()
    claims = jwt.decode(token, secret, algorithms=[algorithm])
    print("python decode(java jwt) sub=", claims.get("sub"), "role=", claims.get("role"), "ph=", claims.get("ph"))


if __name__ == "__main__":
    main()
