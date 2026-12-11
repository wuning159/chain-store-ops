# 参与贡献 · Contributing

[简体中文](#参与贡献) · [English](#english)

## 参与贡献

欢迎提交问题、功能建议、修复、测试和文档。先查找已有讨论，确认是否有人在处理同一个问题。涉及门店角色、营业日、整改单流转或数据迁移的改动，先在 Issue 中说明场景和验收条件。 [查看 Issues](https://github.com/wuning159/chain-store-ops/issues)

### 启动开发环境

- 用 Docker Compose 快速启动独立演示环境，按说明设置本机演示凭据。 [Docker Compose 快速体验](./README.md#docker-compose-快速体验)
- 本机调试需要 Java 21、Node.js 24、PostgreSQL 18 和 MinIO 私有桶。前后端的启动命令、环境变量和端口见对应说明。 [后端启动](./backend/README.md#本机启动) · [前端启动](./frontend/README.md#启动与构建)
- 修改前阅读项目约定、业务规则和接口契约。 [仓库约定](./AGENTS.md) · [开发文档](./docs/DEVELOPMENT.md) · [API 契约](./docs/API.md)

### 代码位置与扩展边界

| 想改的功能 | 从这里开始 |
| --- | --- |
| 照片与对象存储 | 附件模块负责对象读写、照片归属和清理。检查项与整改轮次继续引用附件 ID。 [附件模块](./backend/src/main/java/cn/chainstore/ops/attachment) |
| 检查类型与排期 | 修改模板版本、计划和轮次时，核对门店营业日与已派发任务快照。 [PlanningService](./backend/src/main/java/cn/chainstore/ops/closing/PlanningService.java) · [RoutineRounds](./backend/src/main/java/cn/chainstore/ops/closing/RoutineRounds.java) |
| 异常流转通知 | 消息发布器接收业务动作并写入站内消息。核对接收人、门店权限和重复触发。 [IssueNoticePublisher](./backend/src/main/java/cn/chainstore/ops/notification/IssueNoticePublisher.java) |
| 后台任务 | 参照现有任务的事务和幂等约束。涉及表结构时追加版本递增的迁移。 [派单任务](./backend/src/main/java/cn/chainstore/ops/closing/ClosingGeneration.java) · [超时提醒](./backend/src/main/java/cn/chainstore/ops/notification/IssueNoticePublisher.java) · [Flyway 迁移](./backend/src/main/resources/db/migration) |

### 提交与验证

在 fork 中基于默认分支准备集中于一个目标的 PR。填写相关 Issue、行为变化、实际执行的验证命令和结果。接口、状态、数据库或启动配置变化时，同步更新文档与测试。

- 在 `backend/` 运行 `sh ./mvnw -B verify`，Windows 使用 `./mvnw.cmd -B verify`。验证数据库行为时，先按后端说明设置 `CHAINSTORE_TEST_DB_URL`、测试账号和密码。使用独立的 PostgreSQL 18 测试库，测试账号需要建 schema 权限。未配置测试库时，部分集成用例会跳过。 [后端测试配置](./backend/README.md#验证)
- 在 `frontend/` 运行 `npm ci`、`npm run build` 和 `npm test`。Playwright 使用本机 Chrome 和测试 API 响应。涉及真实上传、对象删除或部署的改动，还需按部署说明在独立的 PostgreSQL 和 MinIO 中验证。 [前端测试说明](./frontend/README.md#启动与构建) · [部署指南](./docs/DEVELOPMENT.md#docker-compose-部署)

复现使用演示或自建测试数据。分享日志、截图或请求时，清除密码、凭据、Cookie、令牌以及真实门店、人员和照片数据。把未运行或跳过的检查写进 PR。

## English

Search existing issues before opening one. For bugs, include the version or commit, the user role, reproduction steps, and expected and actual results. For features, describe the store workflow, who needs it, and an example you would accept. [Open an issue](https://github.com/wuning159/chain-store-ops/issues/new/choose)

Use Docker Compose to start a local demo or follow the backend and frontend setup guides to run from source. The extension map links to attachment storage, check planning, notifications, scheduled jobs, and migrations. [English quick start](./README_EN.md#try-with-docker-compose) · [Backend setup](./backend/README.md#本机启动) · [Frontend setup](./frontend/README.md#启动与构建) · [Extension map](#代码位置与扩展边界)

Keep each pull request focused. List the actual commands and results, including skipped checks. In `backend/`, run `sh ./mvnw -B verify` or `./mvnw.cmd -B verify` on Windows. Configure `CHAINSTORE_TEST_DB_URL` and test credentials for the PostgreSQL 18 integration tests. In `frontend/`, run `npm ci`, `npm run build`, and `npm test` with Chrome installed. Verify storage behavior with a dedicated test database and private MinIO bucket. Share only sanitized logs and synthetic store data.
