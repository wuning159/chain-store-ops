# 闭店流程后端

需要 Java 21、PostgreSQL 18 和可访问的 MinIO 私有桶。首次启动由 Flyway 创建表。先为本地演示准备独立数据库和可迁移的账户，在 MinIO 中创建私有桶，并给应用身份该桶中 `photos/` 对象的上传、读取和删除权限。

从 V6 升级到支持多轮巡检的 V7 时，先停止旧后端实例，再启动新版执行迁移。V7 将派单唯一约束改为计划、营业日和轮次，旧版的派单 SQL 使用原约束。

从 V7 升级到 V8 时，同样先停止旧后端，再启动新版执行迁移。V8 新增异常处理截止时间，按原检查提交时间加 24 小时补齐历史单据。新建异常的时限可通过 `CHAINSTORE_ISSUE_SLA_HOURS` 设置，默认为 24，支持 1 至 720 小时。

升级到 V10 前先停止全部旧后端，并备份数据库和照片。未绑定照片默认保留 24 小时，使用 `CHAINSTORE_ATTACHMENT_RETENTION_HOURS` 调整保留时长，或通过 `CHAINSTORE_ATTACHMENT_CLEANUP_ENABLED=false` 暂停扫描。

从 V10 升级到 V11 时，备份后停止旧后端，让新版执行 Flyway 迁移，并同步发布新版前端。随手报单的 `inspection` 字段为空，旧前端打开这种单据会报错。升级后请刷新已打开的工作台，再开始上报。

从 V11 升级到 V12 时，备份后停止全部旧后端，再发布新版后端与前端。V12 将既有计划保留为每日派发，按最后一张已派检查单的营业日初始化补派进度。新版可配置周、月周期和门店停业／免检日。

从 V12 升级至 V13 时，备份后停止全部旧后端，再启动新版执行迁移并发布新版前端。V13 增加外部通知队列和「超时升级」站内消息。升级及外发默认关闭，现有站内消息继续使用。

从 V13 升级至 V14 时，备份后停止全部旧后端，再启动新版执行迁移并发布新版前端。旧检查项继续按正常／异常填报，原检查结果和照片保持原值。V14 为历史异常补一般等级，原截止时间继续使用。新版前端发布后再启用数值读数或不适用项。 [Slice 7 设计与验收](../docs/plans/07-inspection-readings-and-issue-sla.md)

## 初始化管理员

使用正式数据库首次启动时，配置 `CHAINSTORE_BOOTSTRAP_USERNAME` 与 `CHAINSTORE_BOOTSTRAP_PASSWORD` 创建初始管理员。可通过 `CHAINSTORE_BOOTSTRAP_ORGANIZATION` 指定组织名称。临时密码至少 10 个字符，UTF-8 长度不超过 72 字节。首次登录后修改临时密码，再从「门店与账号」添加门店与成员。初始化完成后可从部署配置移除这两个初始化变量。

以下 `demo` 启动方式会预置有管理权限的 `hq` 账号和北街店演示数据。

## Docker Compose 启动

从仓库根目录按 [Compose 部署指南](../docs/DEVELOPMENT.md#docker-compose-部署) 配置 `.env`。演示使用 `docker compose -f compose.yml -f compose.demo.yml up -d --build --wait`，正式自托管使用 `docker compose up -d --build --wait`，两种模式均从同域 Web 入口访问 API。

正式管理员首次改密后删除三个 `CHAINSTORE_BOOTSTRAP_*` 变量，通过 `docker compose up -d backend` 重新创建后端。升级前先停止旧后端，备份 PostgreSQL 和 MinIO，再启动新版执行 Flyway 迁移。

## 可选外部通知

`CHAINSTORE_NOTIFICATION_WEBHOOKS` 由后端读取，支持通用签名 Webhook 及企业微信、钉钉存量机器人和飞书群通知。默认是空数组 `[]`。`CHAINSTORE_ISSUE_ESCALATION_HOURS` 设为 `1` 至 `720` 时，超过原截止时间及所设时长的未结异常会触发升级，设为 `0` 关闭。Compose 和源码启动使用相同的变量。 [目标配置](../docs/DEVELOPMENT.md#配置外部通知与超时升级) · [通用 Webhook 协议](../docs/API.md#外部通知)

## 本机启动

在 `backend` 目录执行以下命令，按实际环境填写端点及桶名。示例启用 `demo` 配置，连接独立的演示数据库。

### Windows PowerShell 7

```powershell
$env:SPRING_PROFILES_ACTIVE = 'demo'
$env:CHAINSTORE_DB_URL = 'jdbc:postgresql://127.0.0.1:5432/chain_store_ops'
$env:CHAINSTORE_DB_USER = 'chain_store_ops'
$env:CHAINSTORE_DB_PASSWORD = Read-Host 'PostgreSQL 密码' -MaskInput
$env:CHAINSTORE_DEMO_PASSWORD = Read-Host '四个演示账号的共用密码' -MaskInput
$env:CHAINSTORE_STORAGE_ENDPOINT = 'http://127.0.0.1:9000'
$env:CHAINSTORE_STORAGE_BUCKET = 'chain-store-ops'
$env:CHAINSTORE_STORAGE_ACCESS_KEY = Read-Host 'MinIO Access Key' -MaskInput
$env:CHAINSTORE_STORAGE_SECRET_KEY = Read-Host 'MinIO Secret Key' -MaskInput
./mvnw.cmd spring-boot:run '-Dspring-boot.run.arguments=--server.address=127.0.0.1'
```

### Linux 或 macOS

在 Bash 中读取凭据并启动后端。

```bash
export SPRING_PROFILES_ACTIVE=demo
export CHAINSTORE_DB_URL='jdbc:postgresql://127.0.0.1:5432/chain_store_ops'
export CHAINSTORE_DB_USER=chain_store_ops
export CHAINSTORE_STORAGE_ENDPOINT='http://127.0.0.1:9000'
export CHAINSTORE_STORAGE_BUCKET=chain-store-ops

read -rsp 'PostgreSQL 密码：' CHAINSTORE_DB_PASSWORD
printf '\n'
read -rsp '四个演示账号的共用密码：' CHAINSTORE_DEMO_PASSWORD
printf '\n'
read -rsp 'MinIO Access Key：' CHAINSTORE_STORAGE_ACCESS_KEY
printf '\n'
read -rsp 'MinIO Secret Key：' CHAINSTORE_STORAGE_SECRET_KEY
printf '\n'
export CHAINSTORE_DB_PASSWORD CHAINSTORE_DEMO_PASSWORD
export CHAINSTORE_STORAGE_ACCESS_KEY CHAINSTORE_STORAGE_SECRET_KEY

sh ./mvnw spring-boot:run '-Dspring-boot.run.arguments=--server.address=127.0.0.1'
```

也可以用 `sh ./mvnw package` 打包，Windows 使用 `./mvnw.cmd package`。配置好相同的环境变量后，执行 `java -jar target/chain-store-ops-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1`。

- 后端默认端口为 `8080`。探活路径为 `/actuator/health`。前端开发服务默认将 `/api` 转发到 `http://127.0.0.1:8080`。
- `hq`、`manager`、`night`、`morning` 使用同一演示密码。数据库已存在的演示账号会保留原密码。`demo` 配置应只用于独立的演示数据库。
- 存储区域默认是 `us-east-1`，可用 `CHAINSTORE_STORAGE_REGION` 覆盖。存储配置不完整时，登录和工作台仍可使用，照片请求会返回 `503`。
- 北街店营业日在本地时间 06:00 切换。启动补齐未生成的闭店任务，运行期间每分钟补算一次。夜班从工作台提交，目标班次可以提前接手。第一张演示异常编号为 `YC-0042`。
- API 路径及字段见 [联调合同](../docs/API.md)。

## 验证

```powershell
./mvnw.cmd test
$env:CHAINSTORE_TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:5432/chain_store_ops_test'
$env:CHAINSTORE_TEST_DB_USER = 'chain_store_ops'
$env:CHAINSTORE_TEST_DB_PASSWORD = Read-Host '测试 PostgreSQL 密码' -MaskInput
./mvnw.cmd test
```

配置 `CHAINSTORE_TEST_DB_URL` 后，流程测试使用 PostgreSQL 18 随机建 schema 并在结束时清理。测试账户需要在测试库创建 schema 的权限。用例验证 Session/CSRF、MyBatis-Plus 分页、检查和异常同时提交、越权和重复提交、双人抢接、跨营业日交接、退回重提、旧轮次复核和证据归属。业务测试直接登记照片元数据，MinIO 的对象读写另走 HTTP 联调。

用相同测试库环境执行 `./mvnw -Dtest=AttachmentCleanupTest test` 可独立验证未绑定照片清理。Windows 使用 `./mvnw.cmd '-Dtest=AttachmentCleanupTest' test`。真实 MinIO 复验步骤见 [Slice 2 验收标准](../docs/plans/02-orphan-attachments-and-contributing.md#验收标准)。

配置测试库后执行 `./mvnw verify`（Windows 使用 `./mvnw.cmd verify`），在 Maven 汇总中核对通过、失败和跳过数。测试包括随手报的权限、重复请求、整改流转及周报口径。Windows 沙箱限制 Mockito 动态挂载时，可在 `MAVEN_OPTS` 中传入 Maven 本地缓存中的 `-javaagent:<mockito-core.jar 的绝对路径>`，再执行 `./mvnw.cmd '-DforkCount=0' verify`。
