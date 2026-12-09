# 巡班 · 连锁门店运营系统

巡班是面向连锁门店的运营系统。首版从餐饮闭店检查开始。店员发现异常后可以当班整改，也可以交给下一班。店长复核整改，总部沿原单查看交接、照片和处理记录。

当前演示使用预置门店、班次、检查模板和账号，覆盖闭店检查与异常整改的完整流程。

## 工程结构

| 目录 | 内容 |
| --- | --- |
| [backend/](backend/) | Java 21、Spring Boot、MyBatis-Plus，提供业务 API。详见[后端运行说明](backend/README.md)。 |
| [frontend/](frontend/) | Vue、TypeScript、Vite，提供总部、店长和店员工作台。详见[前端运行说明](frontend/README.md)。 |
| [docs/](docs/) | [开发说明](docs/DEVELOPMENT.md)和[首条流程 API 契约](docs/API.md)。 |

## 本地开发

准备 Java 21、Node.js 24、PostgreSQL 18 和 MinIO。先创建演示数据库和 MinIO 私有桶，按[后端运行说明](backend/README.md)配置连接地址和凭据，再依次启动后端和前端。

后端通过环境变量读取 PostgreSQL 连接和对象存储配置：

| 配置 | 用途 |
| --- | --- |
| `CHAINSTORE_DB_URL`、`CHAINSTORE_DB_USER`、`CHAINSTORE_DB_PASSWORD` | PostgreSQL JDBC 地址、用户名和密码。启动时由 Flyway 执行迁移。 |
| `CHAINSTORE_STORAGE_ENDPOINT`、`CHAINSTORE_STORAGE_BUCKET` | MinIO S3 地址和私有桶名。 |
| `CHAINSTORE_STORAGE_ACCESS_KEY`、`CHAINSTORE_STORAGE_SECRET_KEY`、`CHAINSTORE_STORAGE_REGION` | MinIO 凭据和签名区域。区域默认 `us-east-1`。 |
| `SPRING_PROFILES_ACTIVE=demo`、`CHAINSTORE_DEMO_PASSWORD` | 在开发数据库加载演示门店和账号，密码由开发者提供。 |

1. 在 `backend/` 运行 `sh ./mvnw spring-boot:run`，Windows 使用 `.\mvnw.cmd spring-boot:run`。后端默认端口为 8080。
2. 在 `frontend/` 依次运行 `npm ci` 和 `npm run dev`，打开 Vite 打印的地址，默认是 `http://localhost:5173`。Vite 将 `/api` 转发给后端。
3. 用 `night` 提交闭店检查，把门垫标为异常并上传发现照。可当班整改，也可发起交接，由 `morning` 确认接手。
4. 用 `manager` 复核。退回后，当前整改人可在原单补改重提。通过关单后，用 `hq` 按原营业日回看检查和完整时间线。四个演示账号使用本地配置的 `CHAINSTORE_DEMO_PASSWORD`。

## 构建与验证

- 后端用 Maven Wrapper 执行 `verify`，按[后端运行说明](backend/README.md#验证)配置真实 PostgreSQL 测试库。构建产物在 `backend/target/`。
- 前端用 `npm run build` 做类型检查和生产构建，静态产物在 `frontend/dist/`。`npm test` 通过本机 Chrome 验证三端交互及会话过期处理。
- 首轮联调用真实 PostgreSQL 18.7 和 MinIO 跑通了整改、交接、退回重提和关单。重启 MinIO 后，原检查照片可正常读取，文件内容与上传时一致。

## 部署边界

Web 入口托管 `frontend/dist/`，保留 `/api` 路径并转发到 Java 后端。同源部署沿用 Session Cookie 和 CSRF 校验。检查照片和每轮整改照存于 MinIO 私有桶，PostgreSQL 保存附件关联和业务记录。数据库与对象存储各用持久存储，本地演示与后续部署的配置分别管理。
