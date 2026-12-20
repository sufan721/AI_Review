# 备忘录

> 一个**自托管、轻量极简**的备忘录/笔记应用。用 Java + Vue 重新实现。

## 设计理念

1. **自托管、隐私优先**：数据完全掌控在自己手里，无追踪、无广告、无订阅费。
2. **开源、永久免费**：代码开源透明，不绑定任何厂商。
3. **轻量、极简**：纯文本 + Markdown，拒绝复杂富文本的心智负担，界面干净。
4. **快速部署、低资源占用**：一条命令即可跑起来，资源占用小。
5. **可定制、可分享**：支持自定义主题，笔记可对外分享、协作。
6. **API 优先**：提供完整 REST 接口，方便第三方工具与自动化脚本集成。

## 技术栈

| 层 | 技术 | 说明 |
| --- | --- | --- |
| 前端 | Vue 3 + TypeScript + Vite | 纯前端，通过 REST 调用后端 |
| 前端状态/路由 | Pinia + Vue Router | 状态管理与路由 |
| UI | 原生 CSS + CSS 变量 | 项目定位轻量极简，暂不引入组件库 |
| 后端 | Java 17 + Spring Boot 3 | REST 接口服务 |
| 数据访问 | MyBatis-Plus | ORM 数据访问 |
| 数据库 | MySQL 8 | 生产数据库 |
| 缓存/会话 | Redis 7 | 验证码、限流、刷新令牌与黑名单等带 TTL 的状态 |
| 消息队列 | Apache Kafka 3.8（KRaft） | IM 私信实时事件的跨实例广播，替代 Redis Pub/Sub |

## 架构

```
┌─────────────────────────────────────────────┐
│                 前端 (Vue 3)                 │  纯前端,调 REST API
└──────────────────────┬──────────────────────┘
                       │  REST (JSON)
┌──────────────────────▼──────────────────────┐
│               Controller 层                  │  接收请求、参数校验、返回统一结果
├─────────────────────────────────────────────┤
│               Service 层                     │  业务逻辑
├─────────────────────────────────────────────┤
│               Mapper 层                      │  数据访问(MyBatis-Plus)
└──────────────────────┬──────────────────────┘
                       │
                  ┌────▼────┐
                  │  MySQL  │
                  └─────────┘
```

### IM 实时消息链路

`DirectMessageServiceImpl` → `MessageStreamService.publishToUser` → Kafka topic `im-dm-events`（key = 用户 ID）→ 每个后端实例用独立消费者组消费 → `MessageStreamService.deliverToLocal` → 该实例上的 SSE 连接 → 浏览器。

> 每个实例独立 group 是为了「广播」：用户无论连到哪个后端实例都能收到事件。消费者只读最新 offset（`auto-offset-reset: latest`），不回放历史消息；消息正文仍以 MySQL 为准，Kafka 只负责实时通知。

私信事务提交后才失效消息与会话缓存并发送通知；Kafka 或 Redis 失败会记录日志，通知不是可靠消息队列（无事务性 outbox），Redis 回源并发与短暂故障可能造成缓存暂时陈旧。

消息流采用 SSE 而非 WebSocket：服务端发送初始注释和定期心跳，并提示 Nginx 关闭缓冲；客户端校验响应类型，长时间收不到数据时断开并按指数退避重连，页面会提示连接中断。断线期间的消息可重新打开会话从数据库读取。

认证会话缓存使用每用户的 Redis 代次令牌阻止失效前启动的查询重新写入旧状态；令牌不会过期，数量随使用过会话缓存的用户数增长。升级时应同时替换所有后端实例，避免旧实例继续写入无代次保护的缓存。若 Redis 在权限变更时不可用，失效可能失败且旧缓存恢复后仍可使用至 TTL 到期，不能将此机制视为故障期间的即时撤权保证。

### 核心原则

1. **单向依赖**：Controller → Service → Mapper，上层调下层，下层不反向依赖。
2. **分层职责清晰**：Controller 只管收发，Service 管业务，Mapper 管 SQL，互不越界。
3. **前后端分离**：前端只通过 API 通信，不碰数据库。

## 目录结构

```
backend/                          # Java 后端 (Spring Boot)
├── pom.xml
└── src/main/
    ├── java/com/aireview/
    │   ├── AiReviewApplication.java   # 启动类
    │   ├── controller/                # 接口层：收发请求、参数校验
    │   ├── service/                   # 业务层：核心业务逻辑
    │   │   └── impl/                  # 业务实现
    │   ├── mapper/                    # 数据层：MyBatis-Plus Mapper
    │   ├── entity/                    # 数据库实体
    │   ├── dto/                       # 出入参对象 (DTO/VO)
    │   ├── config/                    # 配置 (MyBatis、CORS、拦截器)
    │   ├── security/                  # 鉴权 (JWT 会话、RBAC、验证码、状态存储)
    │   ├── index/                     # 资料切片、嵌入与 Milvus 索引
    │   └── common/                    # 公共 (统一返回 Result、全局异常)
    └── resources/
        ├── application.yml            # 配置文件
        └── mapper/                    # MyBatis XML 映射
frontend/                         # 前端 (Vue 3 + TS)
├── package.json
├── vite.config.ts
└── src/
    ├── api/                           # 接口封装 (fetch + 统一 Result 解析)
    ├── views/                         # 页面
    ├── components/                    # 通用组件
    ├── stores/                        # Pinia 状态
    ├── router/                        # Vue Router 路由
    ├── types/                         # TS 类型定义
    └── utils/                         # 工具函数
docs/                             # 文档、SQL 脚本
```

## 快速开始

前置要求：Docker Desktop（Docker Compose v2）、JDK 17、Node.js 20+。

### IDEA 启动（推荐）

用 IDEA 打开仓库根目录后，右上角运行配置下拉框里可直接选择以下配置（已内置在 `.idea/runConfigurations/`）：

| 运行配置 | 作用 |
| --- | --- |
| **Start All (前后端一键启动)** | 一键拉起基础设施 + 后端 + 前端（推荐） |
| Infra (Docker 基础设施) | 只启动 MySQL / Redis / Kafka / etcd / MinIO / Milvus / Elasticsearch |
| Backend (Maven 通用) | 只启动后端（8080），执行 `deploy/dev-backend.ps1` → `mvnw.cmd spring-boot:run` |
| Backend (Spring Boot · 仅 Ultimate) | 只启动后端（8080），Spring Boot 配置类型，仅 IntelliJ IDEA Ultimate 可用 |
| Frontend (Vite) | 只启动前端（5173），执行 `deploy/dev-frontend.ps1` → `npm run dev` |

> 运行配置全部是 Shell 类型（内部调用 `deploy/*.ps1`），**IntelliJ IDEA Community 也能直接跑**：不需要 Spring 插件，也不需要 Node.js 插件。`Backend (Maven 通用)` 会先等 MySQL 3308 / Redis 6379 端口就绪再启动，所以和 `Infra` 并行点（或直接用 `Start All`）不会出现"容器没起来 → 后端连库失败"。
> `Backend (Spring Boot · 仅 Ultimate)` 依赖 IDEA Ultimate 的 Spring 插件；Community 版点它会提示"未知运行配置类型"，这是预期行为，改用 `Backend (Maven 通用)` 即可（能起服务、能看日志，只是没有 Spring 面板）。

**首次导入后的准备（只需一次）：**

1. **把后端的 Maven 工程导入进来**：右键 `backend/pom.xml` → `Add as Maven Project`（根目录的 `.idea` 里没有 Maven 工程记录，不导入的话模块上没有任何依赖库，Spring 相关的类全部标红）。这一步只影响 IDE 的代码补全/跳转/断点调试，**不影响启动**：`Backend (Maven 通用)` 走的是 `mvnw.cmd`，依赖由 Maven 自己解析。首次同步会解析依赖，之后都走 `~/.m2` 缓存。
2. **JDK**：本机需安装 JDK 17。仓库里的 `.idea/misc.xml` 已把项目 SDK 预设为 `corretto-17`（Amazon Corretto 17）；如果你本机 SDK 名字不同，在 `File → Project Structure → Project` 里改选自己的 JDK 17 即可。
3. 确认 Docker Desktop 已启动（`Infra` / `Start All` 会自动拉起 MySQL/Redis/Kafka/Milvus 等容器，并利用 MySQL 的 initdb 机制自动建表，无需手动执行建表脚本）。注意 `initdb` **只在数据卷为空的首次启动执行**：老实例升级代码后新增的表/列不会自动同步，需按下方「已有实例升级」补一次。
4. 前端依赖：`deploy/dev-frontend.ps1` 会在 `frontend/node_modules` 缺失时自动 `npm install`。

之后日常开发直接点 **Start All (前后端一键启动)** 即可。启动完成后访问：

- 前端：http://localhost:5173
- 后端：http://localhost:8080
- SSO 模拟 IdP：http://localhost:8080/api/auth/sso/mock

> 说明：后端运行配置已内置 DB_URL（`localhost:3308`，对应 Docker 映射端口）、Redis、Kafka（`localhost:9094`）、Milvus 等环境变量，无需手动 export。若只想重启前后端、不重启动基础设施，分别单独运行 Backend 与 Frontend (Vite) 即可。

### 重建数据库（清空并重新建表）

需要把 MySQL 库、Redis 缓存、ES 索引、Milvus 集合全部推倒重来时，在仓库根目录执行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File deploy/db-reset.ps1
```

脚本会：`DROP` 并重建 `memo` 库 → 重新执行 `docs/sql/schema.sql`（28 张表 + 角色/权限种子数据）→ `FLUSHALL` Redis → 删除 `note_search` 索引与 `memo_chunks` 集合（后端会按需重建）。加 `-Force` 可跳过 `REBUILD` 二次确认。

> ⚠️ 会清空全部本地业务数据。重建后空库的第一个注册账号自动获得 `ROLE_ADMIN`。

### 演示前自检（推荐每次演示前跑一次）

在仓库根目录执行：

```bash
bash deploy/preflight.sh
```

脚本会：检查 MySQL / Redis / Kafka / Milvus / Elasticsearch 与前后端是否就绪；基础设施没起来会自动 `docker compose up -d` 并等待健康；**用 `schema.sql` 对账数据库表结构，自动补齐缺失的表与列（幂等）**；核对 ES 索引文档数与 MySQL 笔记数是否一致；最后输出 `✅ 自检通过` 或具体到某一项的 `[FAIL]`。

> Elasticsearch 已配置 `restart: unless-stopped`：进程崩溃或 Docker Desktop 重启后会自动拉起（实测 JVM 被杀后 20s 内恢复健康）。注意 `docker stop` / `docker kill` 属于手动停止，不会自动重启，这是 Docker 的设计，不是故障。

### 数字大屏（资源观测）

登录后左侧导航出现 **大屏**（路由 `/dashboard`）：管理员看全站数据与排行，普通用户只能看到自己的用量。

- **卡片式布局**：顶部 4 张 KPI 卡（累计 Token / 存储占用 / 今日 Token / 活跃用户），下方「趋势折线 + 用户排行」双栏，点击排行中的用户从右侧抽屉展开详情，窄屏自动单列。
- **Token 统计口径**：每次文本模型调用成功后由 `TokenUsageRecorder` 落一条 `token_usage` 明细（取上游返回的真实 `usage` 字段，不估算）；额度按「单人额度 × 用户数」计算。
- **存储统计口径**：附件实际字节 + 文档文件大小 + 笔记正文 UTF-8 字节数，实时汇总。
- **趋势**：日 / 周 / 月三种粒度，缺口补 0 保证折线连续；选中某个用户后只画该用户。
- **排行**：按 Token / 存储 / 调用次数切换排序，支持正反序与用户名搜索。
- **实时刷新**：默认 30 秒自动刷新，可选 15/30/60 秒或关闭；页面隐藏时自动跳过，避免投影切走时空跑请求。
- **数据走 Redis**：聚合结果缓存在 Redis（key 前缀 `dashboard:v1`），请求先读缓存、未命中才回源 MySQL 并回填；每次 Token 记账后对缓存版本号自增，旧缓存立即失效，TTL 默认 15 秒兜底。Redis 不可用时自动退化为直连数据库，不影响页面。

额度与缓存配置在 `backend/src/main/resources/application.yml` 的 `ai-review.dashboard`，可用环境变量覆盖：

```bash
DASHBOARD_TOKEN_QUOTA=200000          # 每人 Token 额度
DASHBOARD_STORAGE_QUOTA_BYTES=209715200 # 每人存储额度（200MB，与单附件上限一致）
DASHBOARD_CACHE_TTL_SECONDS=15        # 大屏缓存 TTL
```

建表脚本：`docs/sql/migrations/006_add_token_usage.sql`（已并入 `schema.sql`）。

> 大屏只统计**真实调用**：没有预置演示数据，`token_usage` 只由实际问答/测试产生。刚部署时曲线为空属于正常——去「问答」提几个问题、或在后台点一次「测试连通性」，数据立刻出现在大屏上（实时刷新默认 30 秒）。

### 已有实例升级（老数据卷补表 / 补列）

MySQL 的 `initdb` 只在数据卷为空的首次启动执行；之后 `schema.sql` 新增的表或列不会自动同步到已有实例，代码升级后页面就会报「服务器内部错误」：

| 症状 | 缺失对象 | 修复脚本 |
| --- | --- | --- |
| 数字大屏 500：`Table 'memo.token_usage' doesn't exist` | `token_usage` 表 | `docs/sql/migrations/006_add_token_usage.sql` |
| 问答页 500：`Unknown column 'first_message_at' in 'field list'` | `chat_session.first_message_at` / `context_turns` / `context_summary` | `docs/sql/migrations/007_add_chat_session_context.sql` |

升级后跑一次 `bash deploy/preflight.sh` 即可：它按 `schema.sql` 对账，缺表导入 `schema.sql`、缺列执行 006/007 迁移（均幂等，不动已有数据），仍有差异会打印缺失清单。手动修复等价命令：

```bash
# 1) 补缺失的表（CREATE TABLE IF NOT EXISTS，幂等）
docker compose -f deploy/docker-compose.yml --env-file deploy/.env cp docs/sql/schema.sql mysql:/tmp/schema.sql
docker compose -f deploy/docker-compose.yml --env-file deploy/.env exec -T mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < /tmp/schema.sql'

# 2) 补缺失的列（CREATE TABLE IF NOT EXISTS 不会给已存在的表加列，必须跑迁移）
docker compose -f deploy/docker-compose.yml --env-file deploy/.env cp docs/sql/migrations/007_add_chat_session_context.sql mysql:/tmp/007.sql
docker compose -f deploy/docker-compose.yml --env-file deploy/.env exec -T mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" memo < /tmp/007.sql'
```

> 约定：`schema.sql` 是全新库的唯一建表来源；**新增列时必须同步在 `docs/sql/migrations/` 提供幂等迁移脚本**，否则老实例升级后相关接口会报 500「服务器内部错误」。

### 手动启动（宿主机运行前后端）

```bash
# 1. 先准备 deploy/.env（首次可复制 deploy/.env.example），启动基础设施并导入表结构
# docs/sql/schema.sql 是唯一建表来源
docker compose -f deploy/docker-compose.yml --env-file deploy/.env up -d --wait mysql redis kafka etcd minio milvus
docker compose -f deploy/docker-compose.yml --env-file deploy/.env cp docs/sql/schema.sql mysql:/tmp/schema.sql
docker compose -f deploy/docker-compose.yml --env-file deploy/.env exec -T mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < /tmp/schema.sql'

# 2. 后端（本机 MySQL 映射在宿主机 3308 端口）
cd backend
# Windows PowerShell: set these variables with $env:DB_URL, $env:DB_USERNAME, $env:DB_PASSWORD, $env:REDIS_HOST, $env:KAFKA_BOOTSTRAP_SERVERS, and $env:MILVUS_HOST, then run .\mvnw.cmd spring-boot:run
DB_URL='jdbc:mysql://localhost:3308/memo?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai' \
  DB_USERNAME=memo DB_PASSWORD=memo REDIS_HOST=localhost KAFKA_BOOTSTRAP_SERVERS=localhost:9094 MILVUS_HOST=localhost \
  ./mvnw spring-boot:run

# 3. 前端
cd frontend
npm install
npm run dev
```

### 手动全容器部署

启动基础设施并导入 schema 后，再构建并启动应用容器（首次初始化不能在 schema 导入前启动后端）：

```bash
docker compose -f deploy/docker-compose.yml --env-file deploy/.env up -d --wait mysql redis kafka etcd minio milvus
docker compose -f deploy/docker-compose.yml --env-file deploy/.env cp docs/sql/schema.sql mysql:/tmp/schema.sql
docker compose -f deploy/docker-compose.yml --env-file deploy/.env exec -T mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < /tmp/schema.sql'
docker compose -f deploy/docker-compose.yml --env-file deploy/.env up -d --build backend frontend
```

容器中的后端使用 Compose 服务名连接 MySQL `mysql:3306`、Redis `redis:6379`、Kafka `kafka:9092`、Milvus `milvus:19530`、Elasticsearch `elasticsearch:9200`，不要改成宿主机映射地址。`ES_PORT` 控制 ES 宿主机映射端口；仅连接其他 ES 服务时才需调整后端的 `ES_HOST` 和 `ES_BACKEND_PORT`。本机 IDE 启动后端时用 `localhost:9094`（Kafka 的 EXTERNAL 监听端口）。远程机器直连 Kafka 时把 `deploy/.env` 的 `KAFKA_EXTERNAL_HOST` 改成部署机地址。默认后端 http://localhost:8080 、前端 http://localhost:8088 ，可在 `deploy/.env` 自定义端口。

默认文件系统附件目录 `/app/data/attachments` 使用 `attachment-data` 持久卷；文件系统附件不包含在数据库快照中，需单独备份该卷。若在后台改过附件目录，还需自行为新目录配置持久化，并迁移旧文件。

**已有部署升级注意：**旧版本未挂载默认附件目录，首次使用新配置重建容器前，须停止附件读写并从旧后端容器备份 `/app/data/attachments`。重建后将备份内容恢复到新卷对应的目录，核对历史附件可下载后再开放写入；否则旧容器内的附件不会自动迁入新卷。保留备份，直到确认迁移成功。

查看后端日志：

```powershell
docker compose -f deploy/docker-compose.yml --env-file deploy/.env logs -f backend
```

停止容器但保留数据库等数据卷：

```powershell
docker compose -f deploy/docker-compose.yml --env-file deploy/.env down
```

不要添加 `-v`，除非确实要删除持久化数据。

## 更多文档

- [architecture.md](./architecture.md) — 项目架构设计说明
- [CONTRIBUTING.md](./CONTRIBUTING.md) — 贡献指南（分支/提交规范、代码红线、PR 流程）
- [docs/需求分析.md](./docs/需求分析.md) — 需求模型、功能编号与验收口径
- [docs/执行路线图-从当前状态到可演示MVP.md](./docs/执行路线图-从当前状态到可演示MVP.md) — 当前执行顺序
- [docs/RBAC-禅道式权限设计讨论稿.md](./docs/RBAC-禅道式权限设计讨论稿.md) — RBAC 方案讨论

## 当前进度

已交付：

- 基础框架：统一 API 响应与异常处理、健康检查、MySQL / Redis / Kafka / Milvus（含 etcd、MinIO）本地编排与 IDEA 一键启动配置；
  IM 私信实时事件经 Kafka 广播到各后端实例，再经 SSE 推送到浏览器。
- 认证：图形验证码、密码登录（失败锁定 + 防枚举）、JWT 会话（jti + 刷新令牌轮换 + 登出黑名单）、
  短信/邮件验证码登录（验证码打印到服务端终端）、找回密码、OIDC 统一身份认证（轻量对接 + 模拟 IdP）、
  RBAC 角色（`ROLE_USER` / `ROLE_ADMIN`）、登录审计日志，以及对应的前端页面与登录态路由守卫。
- 笔记：CRUD、置顶、归档、分页与 Markdown 双栏编辑器（渲染时关闭原生 HTML，避免 XSS）。
- 文件：Markdown 上传（仅 `.md`、限 2MB）、列表、预览、删除与重索引。
- 索引：切片 → 千问百炼嵌入 → Milvus 写入，含 `PENDING` / `INDEXED` / `FAILED` 状态与失败原因。
- 数据持久化：管理后台「数据持久化」面板已接通真实能力——类型化设置（后端校验/规范化）、
  存储与索引概览、手动/自动整库快照（MyBatis 逻辑导出为 zip + SHA-256 校验）、保留期清理、
  校验/下载/删除、恢复前安全快照与事务恢复，恢复后自动重建向量索引。详见
  [数据持久化完成方案](./docs/数据持久化-完成方案.md) §1–12。
  恢复会覆盖用户表但保留快照外的聊天等数据；跨环境恢复或用户 ID 复用可能造成数据归属错误，须先核对身份映射并单独备份保留数据。
- 日志中心：一次看全三类日志——**运行日志**（Logback 文件，按级别/关键字/traceId 筛选）、
  **登录日志**（`sys_login_log`，登录/SSO 成功与失败）、**操作日志**（`sys_operation_log`，
  由 `@OperationLog` 切面记录谁在什么时间做了什么、结果与耗时，参数自动脱敏）。管理员可在
  「实例管理 → 日志中心」按标签页查看，详见 [日志中心完成方案](./docs/日志中心-完成方案.md)。
- 附件存储：管理后台「附件存储」面板可切换新附件的保存位置——本地文件系统（默认·推荐）或
  应用数据库（字节经 MyBatis 存入 `attachment_blob`），仅管理员可改；切换只影响新附件，已存
  附件按各自记录的存储方式读取。含上传/下载/删除、归属校验与用量概览。详见
  [数据持久化完成方案](./docs/数据持久化-完成方案.md) §13。
- RAG 前端：会话列表、知识库问答页、普通聊天页、资料范围选择器与引用卡片已提供，并从知识库
  详情页接入；后端会话/问答接口尚未实现，前端按需求文档契约预留，详见
  [RAG 链路前端方案](./docs/RAG链路前端方案.md)。

未完成（按执行路线图推进）：知识库问答后端接口与 RAG 编排、知识库与成员权限、标签与搜索、分享与主题。

## 测试

```bash
# 后端：集成测试默认用 Testcontainers 起 MySQL 8.4 容器（需要 Docker Desktop）。
# Docker Engine 29+ 需固定客户端 API 版本，已通过 src/test/resources/docker-java.properties 处理。
cd backend
./mvnw test        # Windows PowerShell 用 .\mvnw.cmd test

# 若环境无法启动容器，可指向一个已建表的专用测试库：
TEST_DB_URL='jdbc:mysql://localhost:3308/memo?useUnicode=true&characterEncoding=UTF-8' \
  TEST_DB_USERNAME=memo TEST_DB_PASSWORD=memo \
  ./mvnw test

# 前端
npm --prefix frontend run test -- --run
npm --prefix frontend run build
```

> 集成测试会清空所用库中的业务表，`TEST_DB_URL` 必须指向专用的测试库，不要指向开发库。

