#!/usr/bin/env bash
# 本地启动 Java 后端（开发用）：从 backend/.env 读取数据库/密钥并导出环境变量。
# 用法：bash backend-java/scripts/run-local.sh [jar路径]（默认跑 mvn spring-boot:run）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ENV_FILE="$ROOT/backend/.env"
if [[ ! -f "$ENV_FILE" ]]; then
  echo "缺少 $ENV_FILE" >&2
  exit 1
fi

get_env() {
  grep -m1 "^$1=" "$ENV_FILE" | cut -d= -f2- | tr -d '\r' | sed -e 's/^"//' -e 's/"$//' -e "s/^'//" -e "s/'$//"
}

parse_mysql_url() {
  local url="$1"
  local re='mysql\+pymysql://([^:]+):([^@]+)@([^:/]+):([0-9]+)/([^?]+)'
  if [[ "$url" =~ $re ]]; then
    PARSED_USER="${BASH_REMATCH[1]}"
    PARSED_PASS="${BASH_REMATCH[2]}"
    PARSED_HOST="${BASH_REMATCH[3]}"
    PARSED_PORT="${BASH_REMATCH[4]}"
    PARSED_DB="${BASH_REMATCH[5]}"
  else
    echo "无法解析数据库连接串" >&2
    exit 1
  fi
}

parse_mysql_url "$(get_env DATABASE_URL)"
DB_URL="jdbc:mysql://${PARSED_HOST}:${PARSED_PORT}/${PARSED_DB}?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"
export DB_URL DB_USERNAME="$PARSED_USER" DB_PASSWORD="$PARSED_PASS"

parse_mysql_url "$(get_env MIGRATION_DATABASE_URL)"
MIGRATION_DB_URL="jdbc:mysql://${PARSED_HOST}:${PARSED_PORT}/${PARSED_DB}?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"
export MIGRATION_DB_URL MIGRATION_DB_USERNAME="$PARSED_USER" MIGRATION_DB_PASSWORD="$PARSED_PASS"

export SECRET_KEY="$(get_env SECRET_KEY)"
# 透传 AI / 语音 / 短信 / QQ 相关环境变量（Java 侧配置全部用 ${ENV:} 占位）
for _k in LLM_BASE_URL LLM_API_KEY LLM_MODEL LLM_AGENT_MODEL LLM_VISION_MODEL DASHSCOPE_API_KEY           VOICE_BASE_URL VOICE_API_KEY LLM_TTS_VOICE LLM_TTS_PROMPT LLM_MAX_INPUT_CHARS           FRONTEND_BASE_URL QQ_APP_ID QQ_APP_KEY QQ_REDIRECT_URI SMS_PROVIDER SMS_CODE_TTL_SECONDS           SMS_CODE_COOLDOWN_SECONDS ALIYUN_SMS_ACCESS_KEY_ID ALIYUN_SMS_ACCESS_KEY_SECRET           ALIYUN_SMS_SIGN_NAME ALIYUN_SMS_TEMPLATE_CODE TENCENT_SMS_SECRET_ID TENCENT_SMS_SECRET_KEY           TENCENT_SMS_APP_ID TENCENT_SMS_SIGN_NAME TENCENT_SMS_TEMPLATE_ID TENCENT_SMS_REGION; do
  _v="$(get_env "$_k" || true)"
  if [[ -n "$_v" ]]; then export "$_k=$_v"; fi
done
export REDIS_HOST="${REDIS_HOST:-127.0.0.1}"
export REDIS_PORT="${REDIS_PORT:-6379}"
export SERVER_PORT="${SERVER_PORT:-8081}"

# PATH 上的 java 可能是旧 JDK（本机是 8），优先用 JAVA_HOME 指向的 24/25
JAVA_BIN="java"
if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]]; then
  JAVA_BIN="${JAVA_HOME}/bin/java"
fi

cd "$ROOT/backend-java"
if [[ $# -ge 1 ]]; then
  exec "$JAVA_BIN" -jar "$1"
else
  exec mvn -q -pl campus-server -am spring-boot:run
fi
