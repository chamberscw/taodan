# LoomAI 贡献指南

## 前置

- JDK 21（Gradle 8.14.3）
- Node.js 22 / npm
- Docker Desktop（仅本地 Compose 与 MySQL 需要）

## 一次验证

```bash
make verify                         # 等价于 node scripts/verify.mjs
```

它会执行：控制面 `./gradlew --no-daemon clean build`（50 个测试 + bootJar）、控制台 `npm ci`、TypeScript 检查、Next 生产构建、契约门禁（`contracts` 的 `npm ci` + schema fixtures / OpenAPI `$ref` / 生成类型无漂移 / diff），以及（本机有 Docker Compose 时）`docker compose config --quiet`。

- `SKIP_INSTALL=1`：复用 `apps/console/node_modules` 与 `contracts/node_modules`。
- `SKIP_DOCKER=1`：不执行 Compose 配置校验。
- `GRADLE_CMD=/path/to/gradle`：使用本地 Gradle 8.14.3（例如 wrapper 下载受阻时）。

## 本地环境

```bash
make demo      # 构建并启动 MySQL + control + console，等待健康检查，导入 seed
make logs      # 跟踪 control / console
make down      # 保留 MySQL 数据卷
make reset     # 停止并清空本地 MySQL 数据卷
make help      # 查看全部命令
```

仅需 MySQL 时运行 `docker compose up -d mysql`；随后按 README 的本地开发章节启动两个应用。端口可用 `.env` 的 `LOOM_MYSQL_PORT` / `LOOM_CONTROL_PORT` / `LOOM_CONSOLE_PORT` 调整，不要提交 `.env`。

## 目录约定

- `services/control`：Spring Boot 控制面；Java 21、jOOQ、Flyway。
- `apps/console`：Next.js 控制台；RSC 页面 + Client islands。
- `contracts/schemas/ir/v0.1`：IR v0.1 JSON Schema；`contracts/openapi`：已实现 HTTP 契约；`contracts/fixtures`：有效/无效样例；`contracts/scripts`：验证、代码生成、差异检查。
- `db`：本地初始化与 demo seed，不是生产迁移。
- `scripts/verify.mjs`：CI 与本地共用的一键验证入口。
- `.github/workflows/ci.yml`：一键验证 + Compose 配置校验。

## 提交前

1. 运行 `make verify`；改动 Compose 时额外确认 `docker compose config --quiet`。
2. 新增行为须带测试与失败路径；只写候选，不绕过 ChangeSet 与权限。
3. 不提交 `.env`、`node_modules`、`.next`、`build`、`.gradle` 或本地 IDE 配置。
4. 修改 IR 先改 `contracts/schemas/ir/v0.1/loom-ir.schema.json` 与对应 fixture；运行 `cd contracts && npm run generate`，审阅 diff，必要时 `npm run accept` 并提交 `contract-lock.json` 与生成类型。
5. 修改 HTTP 接口先改 `contracts/openapi/loom-control.v1.yaml`，再补实现、codegen 与测试；`make verify` 会拒绝过期生成类型和未接受的契约差异。
