# chain-store-ops 开发文档

## 首版范围

chain-store-ops 是开源连锁门店运营系统。当前支持餐饮门店的开店检查、营业中巡检和闭店检查。总部查看各店进展，店员提交检查、整改或交班，店长复核本店的整改。演示配置提供北街店的闭店计划，用于复现门垫异常单 YC-0042。

## 门店与用户管理

有管理权限的总部账号可在「门店与账号」中新增门店、设置营业日切换时间、配置班次，并开通总部、店长和店员账号。店长与店员属于一家门店，启用的店员至少有一个班次。总部业务权限与账号管理权限分别授予。

- 新建账号或管理员重置密码后，员工先用临时密码登录，再设置自己的密码。账号停用、改密、调店、换岗或调整班次后，已有会话需要重新登录。
- 调店保留原店的检查、照片和流转历史。有未结异常的员工在原店完成处理或由店长转派后，才能调店、换岗或停用。待接手的异常需要保留可接班的员工，有未结异常的门店需要保留店长。
- 店长可在本店异常详情中，把处理中或待接手的异常转派给其他员工。原交接若仍待接手会取消，流转记录保留原交接和转派原因。待复核的整改先由店长通过或退回，再按单据状态处理。

验收覆盖建店、配班、开户、隔店访问、改密、重置密码、转派后调店和停用会话。已有检查保留生成时的班次名称、截止时间和模板快照。

## 检查模板与计划

总部在「检查计划」中维护可复用的模板，配置检查区域、检查项、异常是否生成整改单以及是否必须拍照，再选检查类型、门店、执行班次、开始营业日和周期。周期可选每日、每周一个或多个星期几、每月指定日期。每月计划遇到没有指定日期的短月会跳过。原有计划继续每日派发。调整周期时，先停用原计划再发布新计划。

计划按对应门店的时区和营业日切换时间计算。当日生效、命中周期且未登记免检时，发布后立即派发。未来计划由定时任务生成，应用启动时补发过去应派的任务。补派使用原营业日生效的模板版本和免检记录，跳过日期也记录派单进度。每个计划进度与检查和轮次在同一事务提交。

- 每次保存编辑会发布模板新版本。每个计划明确选用一个版本，门店可以按各自节奏从下一营业日切换。计划还未开始时，在首份任务上使用选定的版本。
- 停止下发从下一营业日起生效。尚未开始的计划从原开始日期停止。已经下发的任务仍可执行和查看。
- 开店检查截止于执行班次开始时，闭店检查截止于班次结束时。检查计划沿用门店时区和营业日边界。系统保存检查类型、检查项、班次名称、截止时间和模板版本的快照，补发历史任务时选用该营业日生效的版本。
- 同一模板、门店、班次和检查类型的有效期不得重叠。数据库按计划、营业日和轮次防止重复。门店、班次、模板和计划按组织隔离，总部员工具有检查计划权限，账号管理权限单独授予。

### 门店停业与免检

总部在同一页面为指定门店登记停业或免检。登记可从当前营业日起，未来记录可撤销，过去的记录保留供补派核算。免检跳过该店当日尚未派发的全部开店、闭店和营业中巡检，已派出的任务保留并继续统计。派单与日历更新使用同一组织锁，按事务先后生效。门店仍可处理既有异常和提交随手报。详见 [Slice 5 设计与验收标准](./plans/05-inspection-scheduling.md)。

### 营业中巡检

总部发布营业中巡检时，在同一计划内设置 1 至 12 个轮次。每轮包含名称、开放时间和截止时间，均使用门店本地时间。比如在午高峰前安排前厅检查，在下午安排餐具复查。轮次时间须落在同一个营业日内，可以跨午夜，截止可与下一营业日的切换时刻重合。同一计划的轮次时间不能重叠，选定的执行班次决定哪些店员可以填报。

系统在计划当天生成该营业日的全部轮次，保存各轮的检查项、开放时间和截止时间。总部、店长和有资格的店员可提前看到待开始的轮次。开放后可提交，超时仍可补交，提交时间随单据保留。每个计划、营业日和轮次唯一，应用重启补发或并发派单时复用已有结果。各轮分别填报并生成异常，已有整改、交接和店长复核流程继续按原任务追溯。

调整时段时，停止已有计划，再按新时段发布计划。已生成的轮次仍按原时间执行。门店营业日切换时间的调整若会切断后续巡检轮次，先停止相应计划再调整。

## 随手报临时异常

店员和店长在工作台点「随手报异常」可记录营业中临时发现的问题，填写区域、标题和现场说明，也可附一张发现照。店员选自己的班次，店长选本店负责处理的店员和班次。上报后立即生成异常单，沿用原有的整改、交班、转派和复核流程。负责人从工作台或指派消息进入原单。总部可在跟进看板查看临时异常和检查异常。详见 [Slice 4 业务流程与验收标准](./plans/04-ad-hoc-issues.md)。

## 异常超时跟进

异常在建单时获得一个固定的处理截止时间，默认是建单后 24 小时。时限按实际经过的小时数计算，跨营业日仍沿用原截止。交接、转派、退回和记录跟进均沿用同一截止时间。未结异常在超过截止时间后标记超时，关单后退出积压。

店长进入「异常跟进」查看本店的全部未结或超时异常，可按待接手、处理中和待复核筛选。店长在原单中转派处理中或待接手的异常，复核待复核的异常，也可追加跟进记录。记录会进入流转时间线，保留账号、时间和内容。

总部在「异常跟进」按店查看未结数、超时数、三种处理阶段的数量和最久超时时长。列表可按门店和阶段筛选，从异常原单追溯检查。积压覆盖所有营业日，按截止时间从早到晚排列。

部署可用 `CHAINSTORE_ISSUE_SLA_HOURS` 设置新异常的时限，范围为 1 至 720 小时。V8 以原检查的提交时刻加 24 小时补齐历史异常的截止时间。查询以同一个服务端时刻计算列表、门店汇总和超时状态。

## 站内消息

店员和店长在「消息」查看未读数，点开消息进入异常原单。可以按未读筛选、逐条标记已读或全部标记。消息按接收人和当前所属门店隔离，调店后可查看新店发来的消息。

| 业务动作 | 接收人 |
| --- | --- |
| 店长上报临时异常并指定负责人 | 被指派的本店店员 |
| 发起交接 | 目标班次中有接手资格的店员 |
| 提交整改或补改重提 | 本店店长 |
| 退回补改或复核关单 | 本轮整改提交人 |
| 店长转派 | 新负责人 |
| 未结异常超过处理截止 | 本店店长 |
| 未结异常超过处理截止和升级延时 | 本店启用的店长（需开启升级） |

流转消息与原业务写入在同一事务中提交，以交接、整改轮次或转派操作区分来源。定时任务每分钟扫描超时未结异常。数据库按接收人、消息类型和来源去重，同一异常的超时消息对同一店长只发送一次。消息记录触发时发生的动作，原单展示当前负责人和可执行的操作。

验收覆盖各角色接收范围、接手前后原单状态、跨店读取拦截、已读幂等和重复扫描去重。

## 外部通知与超时升级

部署可开启超时升级，在原截止时间的基础上再按实际经过的小时数计时。仅在超过升级时刻且异常仍未结时发出升级提醒。交接、转派、补改及跨营业日沿用原截止时间。停业或免检当天也会扫描未结异常。店长可在「消息」中从「超时升级」打开原单，总部负责人可由订阅升级事件的组织级 Webhook 或群机器人接收提醒。

外发事件和发送记录随原业务事务提交，后台在事务外调用目标服务。数据库按目标 ID、事件类型和来源去重。重启后待发送记录继续处理，超时与升级通知发送前再次检查异常是否已关。接收成功但响应或写库丢失时可能重复投递，通用接收方可按投递 ID 去重。群机器人可能重复显示消息。外发只带门店、异常编号、事件和时间等定位信息。 [出站接口](./API.md#外部通知) · [Slice 6 流程与验收](./plans/06-webhook-and-escalation.md)

## 门店周报

总部按周比较各门店的检查完成情况，可切换到单店。店长查看本店。每周按检查单原营业日的周一至周日归集。同一营业日的开店、闭店及巡检各轮分别计数。

每份已派发检查单归入一类。截止前或截止时提交为按时，截止后提交为迟交，过了截止仍未提交为漏检，其余为未到期。完成率按已提交数除以已提交与漏检的合计。未到期任务、按周期跳过的日期和免检跳过的检查均不进入分母。历史周按查询时的提交状态计算，后续补交会从漏检转为迟交，仍归原周。

周报显示各店合计、七天明细及本周检查生成的异常。未结数反映查询时的状态。重复问题按检查项名称和区域归组，至少出现两次才进入榜单，最多展示十组。每组显示出现次数、涉及门店数、当前未结数，并链接到最近一张异常。

随手报按发现时的门店营业日单列总数和当前未结数。即使当天没有计划检查，该日在随手报明细中也有记录。完成率的分子、分母及重复检查项榜均只取计划检查数据。

验收使用两家门店的多轮检查数据，覆盖周日任务下周一补交、未到期与漏检的分界、同名检查项在不同区域分组、同一检查内多张异常的计数，以及总部和店长的访问范围。

## 工程结构和技术栈

前后端独立构建，放在同一个仓库。部署时，Web 入口、业务 API、数据库和对象存储各自运行。

| 目录或用途 | 选型 |
| --- | --- |
| `backend/` | Java 21、Spring Boot 4.2.0、Spring MVC、Maven Wrapper。负责账号和门店授权、检查、交接、复核、附件授权和看板 API。 |
| `frontend/` | Vue 3、TypeScript、Vite 和 Vue Router。总部、店长、店员共用一个响应式 Web 工程。按钮、弹窗和表单优先复用现有组件或 Reka UI 的交互基础组件，页面样式以已验收原型为准。 |
| Web 入口 | Caddy 托管前端构建产物，将同域 `/api` 转发至 Spring Boot。开发时由 Vite 做代理。 |
| 数据库 | PostgreSQL 18.x、MyBatis-Plus 3.5.19（`mybatis-plus-spring-boot4-starter`）、PostgreSQL JDBC 驱动、Flyway 和 PostgreSQL 模块。迁移脚本随应用版本发布。 |
| 登录与权限 | Spring Security、同源 Session Cookie 和 CSRF 防护。服务端在读取或操作单据时校验组织、门店、角色和当前任务资格。 |
| 定时任务 | Spring `@Scheduled` 生成门店检查任务，启动时补算漏生成的任务。数据库唯一约束保证重复运行不会重复派单。 |
| 附件存储 | MinIO 独立保存照片文件，Java 通过 AWS SDK for Java 2.x 的 S3 客户端访问。PostgreSQL 保存附件元数据、业务归属和时间线。 |
| 接口和测试 | springdoc-openapi 3.2.1、Swagger UI、Actuator、JUnit Jupiter、MockMvc。关键流程使用独立的真实 PostgreSQL 测试库。JUnit 版本由 Spring Boot 管理。 |
| 部署方案 | Docker Compose 编排 Caddy、Spring Boot、PostgreSQL 18 和 MinIO。数据库、照片和 Caddy 状态使用独立持久卷，保留源码启动入口。 |

启动、迁移和测试入口见 [项目说明](../README.md)、[后端运行说明](../backend/README.md)和[前端运行说明](../frontend/README.md)。版本和兼容性可查 [Spring Boot](https://docs.spring.io/spring-boot/system-requirements.html)、[Spring Boot 管理的依赖](https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html)、[Flyway 集成](https://docs.spring.io/spring-boot/how-to/data-initialization.html) 和 [springdoc 兼容矩阵](https://springdoc.org/faq.html)。

数据访问统一走 MyBatis-Plus Mapper。门店、检查模板等单表操作复用 `BaseMapper`。总部统计、行锁和带状态条件的更新在 Mapper XML 中写明确的 SQL，事务由 Spring 管理。列表分页用 MyBatis-Plus 的 PostgreSQL 分页插件，使用时引入同版本的 `mybatis-plus-jsqlparser`。 [MyBatis-Plus 安装](https://www.baomidou.com/getting-started/install/) · [分页插件](https://baomidou.com/en/plugins/pagination/)

MyBatis-Plus 3.5.19 的发布 POM 以 Spring Boot 4.1.0 为依赖基线。初始化工程时对照实际选用的 Spring Boot 4.2.0，用 PostgreSQL 18 验证应用启动、Mapper 读写、事务和分页。 [Starter 发布 POM](https://central.sonatype.com/artifact/com.baomidou/mybatis-plus-spring-boot4-starter/3.5.19)

## 数据库决策

首版使用 **PostgreSQL 18.x**。项目允许一张异常单保留多次交接记录，但同一时刻只能有一条待接手记录。PostgreSQL 可以直接用部分唯一索引，只对待接手记录约束异常单 ID。数据库就能守住这条规则，已接手和已取消的历史记录照常保留。MySQL 8.4 也支持事务、行锁和唯一索引，同样能实现这套流程。这类条件唯一约束可以借助生成列或表达式索引来表达。 [PostgreSQL 部分索引](https://www.postgresql.org/docs/18/indexes-partial.html) · [MySQL 行锁](https://dev.mysql.com/doc/refman/8.4/en/innodb-locking-reads.html) · [MySQL 索引](https://dev.mysql.com/doc/refman/8.4/en/create-index.html)

检查归属用 `date` 存门店营业日，提交、接手和复核时间用 `timestamptz` 存实际发生时间。门店时区和营业日切换规则单独配置，由应用计算归属。开发、集成测试和部署统一使用 PostgreSQL 18，迁移与查询按这一种数据库维护。 [PostgreSQL 日期时间类型](https://www.postgresql.org/docs/18/datatype-datetime.html) · [PostgreSQL 版本支持](https://www.postgresql.org/support/versioning/)

首版部署使用标准 PostgreSQL 18.x 镜像。需要按语义查找历史异常或 SOP 时，可在支持该扩展的 PostgreSQL 18 部署上启用 pgvector，将向量和业务记录保存在同一数据库。检索结果继续按组织和门店权限过滤。 [pgvector 文档](https://github.com/pgvector/pgvector#getting-started)

## 附件存储

首版接入 **MinIO**。异常发现照、每轮整改照各自使用独立的对象键。应用配置提供存储端点、区域、桶名和凭据。桶设为私有，上传和查看经附件 API 校验门店权限。 [MinIO](https://github.com/minio/minio) · [AWS SDK 自定义端点](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/endpoint-config.html)

MinIO 社区上游已归档，社区版按源码分发。Quay 上游镜像无法匿名拉取，Compose 固定使用来自同一上游源码的 `ghcr.io/golithus/minio:RELEASE.2025-10-15T17-29-55Z` 和 `ghcr.io/golithus/mc:RELEASE.2025-08-13T08-35-41Z`（AGPL-3.0），两者均锁定镜像摘要。服务端容器加入 BusyBox（GPL-2.0）的静态 HTTP 探针。也可通过覆盖文件接入已有存储。 [MinIO 社区发布说明](https://github.com/minio/minio/releases/tag/RELEASE.2025-10-15T17-29-55Z) · [社区构建源码](https://github.com/golithus/minio-builds) · [BusyBox 许可证](https://busybox.net/license.html)

后端校验文件大小、类型和上传人，通过 S3 客户端写入 MinIO。对象写入成功后登记附件，提交检查、随手报或整改时在 PostgreSQL 事务内验证附件归属并绑定业务记录。已经提交的证据随单据保留。部署时分别备份 PostgreSQL 和 MinIO 数据。

Web 端在上传现场照或整改照前检查尺寸和大小。最长边超过 1920 像素或文件超过 2 MiB 时，在浏览器内做等比缩小或 JPEG 编码。达标原图沿用原格式，后端继续执行独立的文件校验。

S3 客户端和存储配置集中在附件模块。后续接入阿里云 OSS 时，在这个模块验证签名、上传和下载并增加所需配置或适配。检查、交接和复核继续引用附件 ID。

### 未绑定照片清理

系统每分钟扫描一次，单轮最多清理 50 张已登记、未绑定且超过保留期的照片。`CHAINSTORE_ATTACHMENT_RETENTION_HOURS` 默认是 24，允许 1 至 8760 小时。`CHAINSTORE_ATTACHMENT_CLEANUP_ENABLED=false` 可暂停清理。存储尚未配置时跳过扫描。

清理先在数据库领取附件，再删对象，最后移除记录。被领取的照片无法继续预览或绑定，存储删除失败时保留记录并在 10 分钟后重试。遇到照片 `404` 时可以重新上传。检查项、随手报和整改轮次引用的照片随业务记录保存。清理按数据库记录逐个删除 `photos/` 下的对象，存储管理员自行管理未登记对象和版本历史。

升级到 V10 前先停止全部旧后端并备份数据库与对象存储，再启动新版。详细边界和复验步骤见 [Slice 2 验收标准](./plans/02-orphan-attachments-and-contributing.md#验收标准)。

## Docker Compose 部署

需要支持 Linux 容器的 Docker Engine 和 Docker Compose 2.24.4 或更新版本，覆盖文件用 `!override` 替换继承的端口或依赖。以下命令在仓库根目录执行。PowerShell 可用 `Copy-Item` 替换 `cp`。修改 `.env` 时请使用 UTF-8。 [Compose 合并规则](https://docs.docker.com/reference/compose-file/merge/)

### 本地演示

```sh
cp .env.demo.example .env
# 填入留空的密码，MinIO 管理员和应用使用各自独立的账号与密码
docker compose -f compose.yml -f compose.demo.yml up -d --build --wait
```

访问 `http://localhost:8080`。用 `CHAINSTORE_DEMO_PASSWORD` 登录 `night`、`morning`、`manager` 或 `hq`。演示项目默认名为 `chain-store-ops-demo`，只监听 `127.0.0.1`，使用独立网段和卷。若在同一机器运行正式实例，可为两套配置分别使用 `--env-file`，并设置不同的 `CHAINSTORE_HTTP_PORT`。

### 正式自托管

```sh
cp .env.example .env
# 填写数据库、MinIO 管理员和应用的独立强口令，设置初始管理员凭据
docker compose up -d --build --wait
```

首次登录必须修改临时密码。改密后从 `.env` 删除 `CHAINSTORE_BOOTSTRAP_USERNAME`、`CHAINSTORE_BOOTSTRAP_PASSWORD` 和 `CHAINSTORE_BOOTSTRAP_ORGANIZATION`，执行 `docker compose up -d backend` 重建后端。若还在当前 Shell 中导出过这些变量，一并取消导出。仅重启旧容器会保留旧环境变量。

设置公网 HTTPS 时，将 `CADDY_SITE_ADDRESS` 设为实际域名，设置 `CHAINSTORE_HTTP_PORT=80` 和 `CHAINSTORE_SESSION_COOKIE_SECURE=true`，为 `web.ports` 追加 `443:443`，并让 DNS 指向该入口。Caddy 终止 TLS 并转发同域 `/api`。本地 HTTP 演示使用 `Secure=false`。健康检查经容器内部访问。PostgreSQL、MinIO 和后端均不发布宿主机端口，网关对 Actuator 与 Swagger 路径返回 `404`。

### 配置外部通知与超时升级

`CHAINSTORE_ISSUE_ESCALATION_HOURS` 默认为 `0`，关闭升级，开启时填写 `1` 至 `720`。`CHAINSTORE_NOTIFICATION_WEBHOOKS` 默认为 `[]`，只使用站内消息。两项可以单独配置。

在 Compose `.env` 中用单引号包住一行 JSON。下面配置代表超时 4 小时后，给总部负责人使用的通用接收方发升级提醒。填入本组织 ID、真实接收地址和独立签名密钥后，通过原部署参数执行 `docker compose up -d backend` 重新创建后端。

```dotenv
CHAINSTORE_ISSUE_ESCALATION_HOURS=4
CHAINSTORE_NOTIFICATION_WEBHOOKS='[{"id":"hq-overdue","provider":"WEBHOOK","url":"https://alerts.example.com/chainstore","secret":"replace-with-generated-secret","organizationId":"replace-with-org-id","events":["ISSUE_ESCALATED"]}]'
```

- `id` 在配置内唯一且保持稳定。用 1 至 64 个字母、数字、下划线或短横线，以字母或数字开头。替换接收地址、平台或接收范围时，为新接收方使用新的 ID。仅轮换签名密钥时可保留 ID 和待发送记录。
- 多实例更新配置时，实例只领取与自己订阅的接收地址及范围一致的记录。所有实例移除订阅后，该订阅的待发送记录暂停，恢复原配置后可继续。
- `organizationId` 必填。省略 `storeId` 订阅组织内的全部门店，指定后只订阅该组织内的对应门店。
- `events` 显式填写接收事件，支持交接待接手 `HANDOVER_REQUESTED`、待复核 `REVIEW_REQUESTED`、退回补改 `FIX_RETURNED`、异常逾期 `ISSUE_OVERDUE`、超时升级 `ISSUE_ESCALATED`。开通升级后，当前仍未结的历史异常也可能达到升级条件。
- `url` 使用接收方的 HTTPS 地址。确认群成员有权知悉所选组织或门店的异常，妥善保管 `.env` 以及机器人 URL、签名密钥，避免将实际值提交到仓库或贴到工单。

使用原部署的 Compose 参数查出组织和门店 ID。

```sh
docker compose exec -T postgres sh -c 'psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT id, name FROM organizations ORDER BY name" -c "SELECT id, name, organization_id FROM stores ORDER BY name"'
```

| `provider` | `url` 与 `secret` |
| --- | --- |
| `WEBHOOK` | 填写自有接收方的 HTTPS URL 和双方约定的签名密钥。 |
| `WEWORK` | 使用 `qyapi.weixin.qq.com/cgi-bin/webhook/send` 的完整地址，群机器人 `key` 随 URL 传入，省略 `secret`。 [企业微信群机器人配置](https://developer.work.weixin.qq.com/document/path/99110) |
| `DINGTALK` | 兼容存量自定义群机器人。填写 `oapi.dingtalk.com/robot/send` 及原 `access_token`，`secret` 使用机器人的加签密钥。 [钉钉开发者百科](https://open-dingtalk.github.io/developerpedia/docs/learn/bot/webhook/overview/) · [下线公告](https://open.dingtalk.com/document/orgapp/webhook-bot-offline-notice) |
| `FEISHU` | 使用 `open.feishu.cn/open-apis/bot/v2/hook/` 下的自定义机器人完整地址，`secret` 使用机器人的签名校验密钥。 [飞书自定义机器人](https://open.feishu.cn/document/client-docs/bot-v3/add-custom-bot?lang=zh-CN) |

### 接入已有 MinIO 或 S3 兼容存储

在正式 `.env` 设置 `CHAINSTORE_STORAGE_ENDPOINT`、`CHAINSTORE_STORAGE_REGION`、桶名和应用凭据。外部桶需提前建好并设为私有，给应用授予该桶 `photos/*` 的对象读、写、删权限。端点需从后端容器可达，并支持路径风格的 S3 请求。

```sh
docker compose -f compose.yml -f compose.external-storage.yml up -d --build --wait
```

该覆盖文件停用内置 `minio` 和 `minio-init`。Compose 在合并前校验基础文件中的变量，所以 `.env` 仍需填入两项内置 MinIO 管理员字段，可使用独立生成的占位值。这两个字段在外部存储模式下不会注入运行中的服务。从内置存储切换时，先将已有对象按原键复制到外部桶，再用原配置执行 `docker compose down` 保留原卷，最后启用外部存储覆盖文件。

### 持久化、备份与升级

`docker compose down` 保留命名卷。PostgreSQL 18 的 `postgres-data` 挂载到 `/var/lib/postgresql`，MinIO 对象保存在 `minio-data`，Caddy 证书和配置状态保存在 `caddy-data` 与 `caddy-config`。`down -v` 会删除这些卷。

升级前用本次部署的同一组 `-f` 和 `--env-file` 参数停止后端。用 `pg_dump` 备份 PostgreSQL 数据，另外用有备份权限的账号备份 MinIO 桶及对象。确认备份可用后更新镜像或源码，执行 `docker compose up -d --build --wait`，新版后端启动时由 Flyway 执行迁移。恢复时需对应同一批次的数据库和对象备份。

## 业务规则

### 检查任务

- 总部按门店、检查计划和营业日下发任务。任务记录模板版本和截止时间，修改模板后仍能回看旧检查。
- 检查可在异常未结时正常提交。提交检查和生成异常单在同一事务里完成。只为启用了异常建单规则的异常项建单，每个检查任务的每一项最多生成一张单。
- 总部按营业日统计应做、已交和逾期未交。店员按当前班次查看可操作待办，异常跨班后仍关联原检查单及其营业日。

检查填报在当前浏览器保存 7 天的本机草稿，按账号、门店、检查单区分。打开的页面断网后可继续填写及选图，刷新后联网并重新获取填报权限即可恢复。选好的照片存在本机，若之前的未绑定附件已被后台清理，可用本机照片重新上传。服务端正式提交成功后移除草稿。详见 [Slice 3 范围与验收](./plans/03-inspection-drafts-and-photo-compression.md)。

### 整改、交接、复核

| 动作 | 操作人 | 状态和记录 |
| --- | --- | --- |
| 提交检查并生成异常 | 当班店员 | 异常进入处理中，初始负责人为提交检查的店员。原检查项、说明和现场照片可追溯。 |
| 发起跨班交接 | 当前负责人 | 写明已处理事项和下一步。转为待接手，责任继续由原负责人承担。 |
| 确认接手 | 目标班次中有资格的店员 | 同一单进入处理中，记录接手人和时间并转移责任。 |
| 提交整改 | 当前负责人 | 填写说明、附本轮照片，进入待复核。提交后生成新轮次，保留历史证据。 |
| 退回补改 | 本店店长 | 校验当前轮次并填写原因，原单退回本轮实际提交人。旧照片显示「上次被退回」。 |
| 补改重提 | 当前负责人 | 在原单追加新轮次。本轮说明和照片初始为空。重新交班也保留待补改语义，新证据提交后才记为「补改重提」。 |
| 复核通过 | 本店店长 | 校验当前轮次后关闭原单。总部、店长和店员按权限读取同一条时间线。 |

接口校验组织、门店、班次、操作者和状态。详情接口返回当前用户允许的动作，前端据此显示按钮。交接、接手、整改和复核在事务内锁定异常单并重新检查条件。复核请求必须带整改轮次 ID，旧页面的请求不能改变当前轮次。业务状态、证据引用和时间线同步提交，重复请求不得重复建单、接手或复核。

检查任务、异常单、交接申请、整改轮次分别保存。V11 增加临时上报记录，异常单必须且只能关联一个检查项或一条临时上报记录。上报单保存原始负责人及班次，因网络重试再次建单时可比对首次输入。待补改由最新整改轮次的复核结果判断。发现照关联检查项或临时上报记录，每轮整改照单独保留。

## 开发与验收

验收覆盖门店和账号、开店与闭店检查、整改与跨班、店长复核和总部看板。优先复用仓库现有逻辑与框架能力，常见的登录、参数校验、事务、迁移和 API 文档用已选组件。业务注释用中文，讲清责任转移、跨天归属、事务保护等容易误解的规则。完整约定见 [AGENTS.md](../AGENTS.md)。

| 验收用例 | 预期结果 |
| --- | --- |
| 同一门店班次用同一模板发布开店和闭店计划 | 两种任务均可派发，开店截止于班次开始，闭店截止于班次结束。开店异常可整改、交接和复核。 |
| 在同一营业日发布三轮巡检并重复派单 | 总部能区分待开始、待提交、已提交和逾期。每轮独立填报且只生成一次，开窗前提交被拒绝，逾期可以补交。 |
| 发布跨午夜轮次并从第二天补发 | 轮次随原营业日查询，按生效模板补发，历史轮次仍保留原版本和开放时间。 |
| 异常跨班交接、退回补改后超过截止 | 沿用原截止。店长按阶段定位并记录跟进，总部可按门店看到跨日积压。关单后从积压移除。 |
| 提交全正常检查或含多项异常的检查 | 全正常时只完成检查。多个启用建单规则的异常项各生成一张单，检查项和原异常单可相互追溯。 |
| 重复生成或提交同一份检查 | 任务和异常均只生成一次，检查已交与异常未结可同时显示。 |
| 当班直接整改后由店长退回 | 退给实际提交人。下一班未收到交接时只有查看入口。 |
| 发起交接后两人同时尝试接手 | 确认前归原负责人，确认后只有一位目标班次员工接手成功，时间线只记一次，原负责人仅能查看。 |
| 退回后再交给下一班 | 交接和接手期间仍显示被退回的旧证据。新负责人补证后，把新轮次记为补改重提。 |
| 店长从旧页面通过或退回前一轮 | 请求被拒绝，最新轮次保持原状态。 |
| 访问其他门店的单据或附件 | 当前账号访问范围之外的读取和写入都被拒绝。 |
| 重新创建应用容器后查看已关闭异常 | 检查照和每轮整改照仍从 MinIO 读取，图片归属与历史记录一致。 |
| 跨午夜接手并关单 | 总部按原营业日查到完整记录，待办随新班次更新。 |

需要 AI 时，先从已完成事项和未结异常生成交接摘要草稿，交由店员确认后提交。
