#!/usr/bin/env bash
# =====================================================================
# AI_Review 离线部署包打包脚本
#
# 用法：
#   bash deploy/build-offline-bundle.sh            # 版本号默认取当前日期
#   bash deploy/build-offline-bundle.sh 1.0.0      # 指定版本号
#
# 产物：dist/offline/AI_Review-offline-<版本>.zip
#   内含 backend / frontend / Elasticsearch 自建镜像 + mysql、redis、kafka、etcd、minio、milvus
#   以及 docker-compose.yml、.env.example、sql/schema.sql、导入脚本、README
# =====================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

VERSION="${1:-$(date +%Y%m%d)}"
if [[ ! "$VERSION" =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$ ]]; then
  echo "版本号只能包含字母、数字、点、下划线和连字符，且须以字母或数字开头" >&2
  exit 1
fi
export AIREVIEW_VERSION="$VERSION"

OUT_DIR="$ROOT/dist/offline"
BUNDLE="$OUT_DIR/AI_Review-offline-$VERSION"

# compose 中引用的全部镜像（顺序即 docker load 顺序）
IMAGES=(
  "mysql:8.4"
  "redis:7.4"
  "apache/kafka:3.8.1"
  "quay.io/coreos/etcd:v3.5.18"
  "minio/minio:RELEASE.2024-10-13T13-34-11Z"
  "milvusdb/milvus:v2.5.5"
  "aireview-elasticsearch:8.13.4"
  "aireview-backend:$VERSION"
  "aireview-frontend:$VERSION"
)

log() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }

# --- 0. 前置检查 -----------------------------------------------------
command -v docker >/dev/null || { echo "未找到 docker" >&2; exit 1; }
docker info >/dev/null 2>&1 || { echo "Docker 引擎未运行，请先启动 Docker Desktop" >&2; exit 1; }
command -v gzip >/dev/null || { echo "未找到 gzip" >&2; exit 1; }

log "版本 $VERSION，输出目录 $BUNDLE"
rm -rf "$BUNDLE"
mkdir -p "$BUNDLE/images" "$BUNDLE/sql"

# --- 1. 构建自建镜像 -------------------------------------------------
log "构建 backend / frontend / Elasticsearch 镜像"
docker compose -f deploy/docker-compose.yml build backend frontend elasticsearch

# --- 2. 检查中间件镜像（本地已有则跳过 registry） ---------------------
# 注意：镜像已存在时仍执行 docker pull 会先去 registry 校验 digest，
# 网络受限的环境会长时间卡住，因此优先复用本地镜像。
log "检查中间件镜像"
for img in "${IMAGES[@]}"; do
  case "$img" in
    aireview-*) continue ;;
  esac
  if docker image inspect "$img" >/dev/null 2>&1; then
    echo "  reuse $img"
  else
    echo "  pull  $img"
    timeout 900 docker pull --quiet "$img" >/dev/null || {
      echo "镜像拉取失败（或超时）：$img" >&2
      exit 1
    }
  fi
done

# --- 3. docker save -> images/*.tar.gz -------------------------------
log "导出镜像（压缩中，全量约 1.5~2.5GB，视网络/磁盘耗时几分钟）"
: > "$BUNDLE/images/manifest.txt"
for img in "${IMAGES[@]}"; do
  file="$(echo "$img" | sed 's|[/:]|_|g').tar.gz"
  printf '  %-45s -> %s\n' "$img" "$file"
  docker save "$img" | gzip -3 > "$BUNDLE/images/$file"
  size=$(du -h "$BUNDLE/images/$file" | cut -f1)
  id=$(docker inspect --format '{{.Id}}' "$img" | cut -c1-19)
  printf '%s\t%s\t%s\t%s\n' "$img" "$file" "$id" "$size" >> "$BUNDLE/images/manifest.txt"
done

# --- 4. 组装部署文件 -------------------------------------------------
log "组装部署文件"
cp deploy/docker-compose.offline.yml "$BUNDLE/docker-compose.yml"
cp docs/sql/schema.sql "$BUNDLE/sql/schema.sql"
{
  echo "# 离线包版本号（与 images/ 内镜像 tag 对应，勿随意修改）"
  echo "AIREVIEW_VERSION=$VERSION"
  echo
  cat deploy/.env.example
} > "$BUNDLE/.env.example"

cat > "$BUNDLE/load-images.sh" <<'EOF'
#!/usr/bin/env bash
# 导入离线包内全部镜像（Linux / macOS / Git Bash）
set -euo pipefail
cd "$(dirname "$0")"
for f in images/*.tar.gz; do
  echo "==> loading $f"
  docker load -i "$f"
done
echo "全部镜像导入完成"
EOF
chmod +x "$BUNDLE/load-images.sh"

cat > "$BUNDLE/load-images.ps1" <<'EOF'
# 导入离线包内全部镜像（Windows PowerShell）
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
Get-ChildItem "images\*.tar.gz" | ForEach-Object {
    Write-Host "==> loading $($_.Name)"
    docker load -i $_.FullName
    if ($LASTEXITCODE -ne 0) { throw "导入失败: $($_.Name)" }
}
Write-Host "全部镜像导入完成"
EOF

cat > "$BUNDLE/README.md" <<EOF
# AI_Review 离线部署包 v$VERSION

## 包内容

| 路径 | 说明 |
| --- | --- |
| \`images/*.tar.gz\` | 9 个镜像：backend、frontend、Elasticsearch + mysql、redis、kafka、etcd、minio、milvus |
| \`images/manifest.txt\` | 镜像名 / 文件名 / ImageId / 压缩后体积 |
| \`docker-compose.yml\` | 离线编排（只用本地镜像，不含 build） |
| \`.env.example\` | 环境变量模板（含数据库口令、端口） |
| \`sql/schema.sql\` | 建表脚本，MySQL 首次初始化自动执行 |
| \`load-images.sh\` / \`load-images.ps1\` | 一键导入镜像 |

## 部署步骤

1. **解压**到目标机器，进入解压后的目录。

2. **导入镜像**（二选一，注意先确认 \`docker info\` 正常）：

   \`\`\`bash
   bash load-images.sh
   \`\`\`

   \`\`\`powershell
   powershell -ExecutionPolicy Bypass -File .\load-images.ps1
   \`\`\`

3. **准备环境变量**，务必改掉默认密码：

   \`\`\`bash
   cp .env.example .env
   \`\`\`

4. **启动**：如果从旧版升级，先停止附件读写并备份旧后端容器内的 \`/app/data/attachments\`；重建后将备份恢复到新卷对应目录，验证历史附件可下载后再开放写入。新卷不会自动迁移旧容器内的文件。

   \`\`\`bash
   docker compose up -d
   \`\`\`

5. **访问**：前端 http://localhost:8088 ，后端 http://localhost:8080 。
   首次启动 MySQL 初始化约 30~60 秒，Milvus 冷启动约 1 分钟，稍等再访问。

## 端口与数据

- 端口：前端 8088、后端 8080、MySQL 3308、Redis 6379、Kafka 9094、Elasticsearch 9200（宿主机端口可在 \`.env\` 中配置）；Milvus 使用 19530/9091。
- 数据卷：\`mysql-data\`、\`redis-data\`、\`kafka-data\`、\`etcd-data\`、\`minio-data\`、\`milvus-data\`、\`es-data\`、\`backup-data\`、\`attachment-data\`，随 \`docker compose down\` 保留；要彻底清空需加 \`-v\`。
- 备份快照落在 \`backup-data\` 卷的 \`/var/lib/aireview/backups\`。
- 默认文件系统附件落在 \`attachment-data\` 卷的 \`/app/data/attachments\`，不包含在数据库快照中，需单独备份；自定义附件目录须另行挂载并迁移。

## 常见问题

| 现象 | 处理 |
| --- | --- |
| 后端反复重启，日志提示连不上 MySQL | 等 mysql 健康检查通过（\`docker compose ps\`），或看 \`docker compose logs mysql\` |
| 端口被占用 | 改 \`.env\` 里的 \`FRONTEND_PORT\` / \`BACKEND_PORT\` / \`MYSQL_PORT\` 后 \`docker compose up -d\` |
| 镜像导入报 \`no space left\` | 目标机预留 ≥ 6GB 磁盘（镜像 + 数据卷） |
| 升级到新版本 | 先按上面的附件迁移说明备份旧容器文件，再用新包 \`load-images\`、修改 \`.env\` 的 \`AIREVIEW_VERSION\` 并启动 |
EOF

# --- 5. 打包 zip -----------------------------------------------------
log "压缩为 zip"
python - "$BUNDLE" "$OUT_DIR/AI_Review-offline-$VERSION.zip" <<'PY'
import os, sys, zipfile

src, out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
    for base, _, files in os.walk(src):
        for name in sorted(files):
            full = os.path.join(base, name)
            arc = os.path.relpath(full, os.path.dirname(src)).replace(os.sep, "/")
            # 镜像与 schema 已是压缩/小文件，直接存储，避免二次压缩浪费 CPU
            stored = name.endswith((".tar.gz", ".sql")) or name == "manifest.txt"
            z.write(full, arc, compress_type=zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED)
print("zip:", out)
PY

# --- 6. 汇总 ---------------------------------------------------------
ZIP_PATH="$OUT_DIR/AI_Review-offline-$VERSION.zip"
log "完成"
echo "  包路径: $ZIP_PATH"
echo "  包体积: $(du -h "$ZIP_PATH" | cut -f1)"
echo "  内容清单:"
sed 's/^/    /' "$BUNDLE/images/manifest.txt"
echo
echo "  清理中间产物: rm -rf $BUNDLE"
