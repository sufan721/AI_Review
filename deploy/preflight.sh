#!/usr/bin/env bash
# 演示前自检：确认 MySQL / Redis / Milvus / Elasticsearch 与前后端都可用。
# 缺失的基础设施会自动拉起并等待健康；只做"补齐与检查"，不删除任何数据。
#
# 用法（任选其一）：
#   bash deploy/preflight.sh
#   ./deploy/preflight.sh
#
# 退出码：0 = 全部就绪；1 = 存在未就绪项（脚本会打印具体哪一项）。

set -u

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

COMPOSE=(docker compose -f deploy/docker-compose.yml --env-file deploy/.env)
ES_URL="http://localhost:9200"
BACKEND_URL="http://localhost:8080"
FAILED=0

say()  { printf '%s\n' "$*"; }
ok()   { printf '  \033[32m[ OK ]\033[0m %s\n' "$*"; }
warn() { printf '  \033[33m[WARN]\033[0m %s\n' "$*"; }
bad()  { printf '  \033[31m[FAIL]\033[0m %s\n' "$*"; FAILED=1; }

command -v docker >/dev/null 2>&1 || { bad "未找到 docker 命令"; exit 1; }
docker info >/dev/null 2>&1 || { bad "Docker 未启动，请先开启 Docker Desktop"; exit 1; }

say "== 1. 基础设施容器 =="

# 服务名 -> 容器名
declare -A CONTAINER=(
  [mysql]=deploy-mysql-1
  [redis]=deploy-redis-1
  [milvus]=deploy-milvus-1
  [elasticsearch]=deploy-elasticsearch-1
)

wait_healthy() {
  local name="$1" container="$2" timeout="${3:-180}" waited=0 status health
  while [ "$waited" -lt "$timeout" ]; do
    status=$(docker inspect "$container" --format '{{.State.Status}}' 2>/dev/null || echo missing)
    health=$(docker inspect "$container" --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' 2>/dev/null || echo none)
    if [ "$status" = "running" ] && { [ "$health" = "healthy" ] || [ "$health" = "none" ]; }; then
      return 0
    fi
    sleep 3
    waited=$((waited + 3))
  done
  return 1
}

for service in mysql redis milvus elasticsearch; do
  container="${CONTAINER[$service]}"
  status=$(docker inspect "$container" --format '{{.State.Status}}' 2>/dev/null || echo missing)
  policy=$(docker inspect "$container" --format '{{.HostConfig.RestartPolicy.Name}}' 2>/dev/null || echo none)

  if [ "$status" != "running" ]; then
    warn "$service 未运行（$status），正在拉起…"
    "${COMPOSE[@]}" up -d "$service" >/dev/null 2>&1
  fi

  timeout=180
  [ "$service" = "elasticsearch" ] && timeout=240
  if wait_healthy "$service" "$container" "$timeout"; then
    ok "$service 运行中（restart=$policy）"
  else
    bad "$service 在 ${timeout}s 内未就绪，查看日志：docker logs --tail 50 $container"
  fi
done

say ""
say "== 2. 数据库表结构（与 schema.sql 对账） =="

# MySQL 的 initdb 只在数据卷为空的首次启动执行；老实例升级后新增的表/列不会自动同步，
# 典型症状：数字大屏 500「Table 'memo.token_usage' doesn't exist」、
#          问答页 500「Unknown column 'first_message_at'」。
# 这里按 schema.sql 对账，缺表导入 schema.sql（幂等），缺列执行 migrations（幂等）。
DB_NAME=$(sed -n 's/^MYSQL_DATABASE=//p' deploy/.env 2>/dev/null | tr -d '\r' | head -1)
DB_NAME=${DB_NAME:-memo}

if ! docker inspect deploy-mysql-1 --format '{{.State.Status}}' 2>/dev/null | grep -q '^running'; then
  bad "MySQL 未运行，无法校验表结构"
else
  EXPECTED=$(mktemp)
  ACTUAL=$(mktemp)
  trap 'rm -f "$EXPECTED" "$ACTUAL"' EXIT

  # 抽取 schema.sql 中每张表的列，格式 table.column
  awk '
    /CREATE TABLE IF NOT EXISTS/ {intable=1; match($0,/`[^`]+`/); t=substr($0,RSTART+1,RLENGTH-2); next}
    intable && /^\) ENGINE/ {intable=0; next}
    intable && /^  `/ {match($0,/`[^`]+`/); c=substr($0,RSTART+1,RLENGTH-2); print t "." c}
  ' docs/sql/schema.sql | LC_ALL=C sort -u > "$EXPECTED"

  db_columns() {
    docker exec -e AIREVIEW_DB="$DB_NAME" deploy-mysql-1 sh -c \
      'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "SELECT table_name, column_name FROM information_schema.columns WHERE table_schema = \"$AIREVIEW_DB\""' \
      2>/dev/null | tr -d '\r' | awk 'NF >= 2 {print $1 "." $2}'
  }
  db_columns | LC_ALL=C sort -u > "$ACTUAL"

  MISSING_TABLES=$(comm -23 <(cut -d. -f1 "$EXPECTED" | LC_ALL=C sort -u) \
                            <(cut -d. -f1 "$ACTUAL" | LC_ALL=C sort -u))
  MISSING_COLS=$(comm -23 "$EXPECTED" "$ACTUAL")

  if [ -n "$MISSING_TABLES" ]; then
    warn "缺少表：$(echo "$MISSING_TABLES" | tr '\n' ' ')，正在导入 schema.sql…"
    if [ "$DB_NAME" != "memo" ]; then
      bad "schema.sql 固定使用库名 memo，当前 MYSQL_DATABASE=$DB_NAME，请人工确认后再升级"
    elif docker cp docs/sql/schema.sql deploy-mysql-1:/tmp/aireview-schema.sql >/dev/null 2>&1 &&
         docker exec deploy-mysql-1 sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < /tmp/aireview-schema.sql' >/dev/null 2>&1; then
      ok "已补齐缺失表（CREATE TABLE IF NOT EXISTS，不改动已有数据）"
    else
      bad "schema.sql 导入失败，请参考 README「已有实例升级」手动执行"
    fi
  fi

  if [ -n "$MISSING_COLS" ]; then
    warn "缺少列：$(echo "$MISSING_COLS" | tr '\n' ' ')，正在执行 migrations…"
    MIGRATION_OK=1
    for migration in "$ROOT_DIR"/docs/sql/migrations/00[67]_*.sql; do
      [ -f "$migration" ] || continue
      base=$(basename "$migration")
      docker cp "$migration" "deploy-mysql-1:/tmp/$base" >/dev/null 2>&1
      docker exec deploy-mysql-1 sh -c \
        "mysql -uroot -p\"\$MYSQL_ROOT_PASSWORD\" \"$DB_NAME\" < /tmp/$base" >/dev/null 2>&1 \
        || { bad "迁移 $base 执行失败"; MIGRATION_OK=0; }
    done
    [ "$MIGRATION_OK" -eq 1 ] && ok "已执行 006 / 007 迁移（幂等）"
  fi

  db_columns | LC_ALL=C sort -u > "$ACTUAL"
  STILL_MISSING=$(comm -23 "$EXPECTED" "$ACTUAL")
  if [ -n "$STILL_MISSING" ]; then
    bad "仍有未同步的表/列：$(echo "$STILL_MISSING" | tr '\n' ' ') → 请补充 docs/sql/migrations 脚本"
  else
    ok "表结构与 schema.sql 一致（$(wc -l < "$EXPECTED" | tr -d ' ') 个列定义）"
  fi
fi

say ""
say "== 3. Elasticsearch 集群与索引 =="

if curl -fs -m 5 "$ES_URL/_cluster/health" >/dev/null 2>&1; then
  es_status=$(curl -fs -m 5 "$ES_URL/_cluster/health" | sed -n 's/.*"status":"\([a-z]*\)".*/\1/p')
  case "$es_status" in
    green)  ok "集群状态 green" ;;
    yellow) ok "集群状态 yellow（单节点无副本，正常）" ;;
    *)      bad "集群状态 ${es_status:-unknown}，检索会不可用" ;;
  esac

  es_count=$(curl -fs -m 5 "$ES_URL/note_search/_count" 2>/dev/null | sed -n 's/.*"count":\([0-9]*\).*/\1/p')
  if [ -n "${es_count:-}" ]; then
    ok "索引 note_search 文档数 = $es_count"
  else
    warn "索引 note_search 尚不存在（首次写入笔记时会自动创建）"
  fi

  # 与 MySQL 对账：ES 落后说明有笔记未同步，演示前最好补一次重建索引
  db_count=$(docker exec deploy-mysql-1 sh -c \
    'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "select count(*) from memo.note"' 2>/dev/null | tr -d '\r')
  if [ -n "${db_count:-}" ] && [ -n "${es_count:-}" ]; then
    if [ "$es_count" -lt "$db_count" ]; then
      warn "ES($es_count) 少于 MySQL($db_count)，可能有笔记未同步；可在笔记详情点「重建索引」或调用管理员重建接口"
    else
      ok "ES 与 MySQL 文档数一致（$es_count）"
    fi
  fi
else
  bad "无法访问 $ES_URL/_cluster/health"
fi

say ""
say "== 4. 应用层 =="

code=$(curl -s -o /dev/null -m 5 -w '%{http_code}' "$BACKEND_URL/api/auth/captcha" 2>/dev/null || echo 000)
if [ "$code" = "200" ]; then ok "后端 $BACKEND_URL 正常（HTTP 200）"; else bad "后端 $BACKEND_URL 异常（HTTP $code），请在 IDEA 重跑 Backend"; fi

for fe in "http://localhost:5173" "http://localhost:8088"; do
  code=$(curl -s -o /dev/null -m 3 -w '%{http_code}' "$fe" 2>/dev/null || echo 000)
  [ "$code" = "200" ] && { ok "前端 $fe 正常"; break; }
done
[ "$code" = "200" ] || warn "前端 5173/8088 均未响应，演示前记得启动 Frontend (Vite)"

say ""
if [ "$FAILED" -eq 0 ]; then
  say "✅ 自检通过，可以开始演示。"
else
  say "❌ 存在未就绪项，请按上面 [FAIL] 提示处理后重跑本脚本。"
fi
exit "$FAILED"
