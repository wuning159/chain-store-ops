# chain-store-ops 开发文档

## 首版范围

chain-store-ops 是开源连锁门店运营系统。首版以餐饮闭店场景验收。总部配置检查任务并查看各店进展，店员提交检查、整改或交班，店长复核本店的整改。使用演示数据复现北街店的门垫异常单 YC-0042。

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
| 部署方案 | Caddy、Spring Boot、PostgreSQL 和 MinIO 各自运行。PostgreSQL 与 MinIO 各用独立持久卷。本轮代码提供前后端启动和构建命令，Compose 编排留在部署阶段。 |

启动、迁移和测试入口见 [项目说明](../README.md)、[后端运行说明](../backend/README.md)和[前端运行说明](../frontend/README.md)。版本和兼容性可查 [Spring Boot](https://docs.spring.io/spring-boot/system-requirements.html)、[Spring Boot 管理的依赖](https://docs.spring.io/spring-boot/appendix/dependency-versions/coordinates.html)、[Flyway 集成](https://docs.spring.io/spring-boot/how-to/data-initialization.html) 和 [springdoc 兼容矩阵](https://springdoc.org/faq.html)。

数据访问统一走 MyBatis-Plus Mapper。门店、检查模板等单表操作复用 `BaseMapper`。总部统计、行锁和带状态条件的更新在 Mapper XML 中写明确的 SQL，事务由 Spring 管理。列表分页用 MyBatis-Plus 的 PostgreSQL 分页插件，使用时引入同版本的 `mybatis-plus-jsqlparser`。 [MyBatis-Plus 安装](https://www.baomidou.com/getting-started/install/) · [分页插件](https://baomidou.com/en/plugins/pagination/)

MyBatis-Plus 3.5.19 的发布 POM 以 Spring Boot 4.1.0 为依赖基线。初始化工程时对照实际选用的 Spring Boot 4.2.0，用 PostgreSQL 18 验证应用启动、Mapper 读写、事务和分页。 [Starter 发布 POM](https://central.sonatype.com/artifact/com.baomidou/mybatis-plus-spring-boot4-starter/3.5.19)

## 数据库决策

首版使用 **PostgreSQL 18.x**。项目允许一张异常单保留多次交接记录，但同一时刻只能有一条待接手记录。PostgreSQL 可以直接用部分唯一索引，只对待接手记录约束异常单 ID。数据库就能守住这条规则，已接手和已取消的历史记录照常保留。MySQL 8.4 也支持事务、行锁和唯一索引，同样能实现这套流程。这类条件唯一约束可以借助生成列或表达式索引来表达。 [PostgreSQL 部分索引](https://www.postgresql.org/docs/18/indexes-partial.html) · [MySQL 行锁](https://dev.mysql.com/doc/refman/8.4/en/innodb-locking-reads.html) · [MySQL 索引](https://dev.mysql.com/doc/refman/8.4/en/create-index.html)

检查归属用 `date` 存门店营业日，提交、接手和复核时间用 `timestamptz` 存实际发生时间。门店时区和营业日切换规则单独配置，由应用计算归属。开发、集成测试和部署统一使用 PostgreSQL 18，迁移与查询按这一种数据库维护。 [PostgreSQL 日期时间类型](https://www.postgresql.org/docs/18/datatype-datetime.html) · [PostgreSQL 版本支持](https://www.postgresql.org/support/versioning/)

首版部署使用标准 PostgreSQL 18.x 镜像。需要按语义查找历史异常或 SOP 时，可在支持该扩展的 PostgreSQL 18 部署上启用 pgvector，将向量和业务记录保存在同一数据库。检索结果继续按组织和门店权限过滤。 [pgvector 文档](https://github.com/pgvector/pgvector#getting-started)

## 附件存储

首版接入 **MinIO**。异常发现照、每轮整改照各自使用独立的对象键。应用配置提供存储端点、区域、桶名和凭据。桶设为私有，上传和查看经附件 API 校验门店权限。 [MinIO](https://github.com/minio/minio) · [AWS SDK 自定义端点](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/endpoint-config.html)

MinIO 社区上游已归档，社区版按源码分发。部署支持接入已有的 MinIO 实例。自带的 Compose 示例在构建和上传、下载验证通过后固定 MinIO 镜像版本。 [MinIO 社区发布说明](https://github.com/minio/minio/releases/tag/RELEASE.2025-10-15T17-29-55Z)

后端校验文件大小、类型和上传人，通过 S3 客户端写入 MinIO。对象写入成功后登记附件，检查或整改提交时在 PostgreSQL 事务内验证附件归属并绑定本轮记录。待绑定附件可在过期后清理，已经提交的证据随单据保留。部署时分别备份 PostgreSQL 和 MinIO 数据。

S3 客户端和存储配置集中在附件模块。后续接入阿里云 OSS 时，在这个模块验证签名、上传和下载并增加所需配置或适配。检查、交接和复核继续引用附件 ID。

## 业务规则

### 检查任务

- 总部按门店、检查计划和营业日下发任务。任务记录模板版本和截止时间，修改模板后仍能回看旧检查。
- 检查可在异常未结时正常提交。提交检查和生成异常单在同一事务里完成。只为启用了异常建单规则的异常项建单，每个检查任务的每一项最多生成一张单。
- 总部按营业日统计应做、已交和逾期未交。店员按当前班次查看可操作待办，异常跨班后仍关联原检查单及其营业日。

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

检查任务、异常单、交接申请、整改轮次分别保存。待补改由最新整改轮次的复核结果判断，补改期间发起交接或接手时继续保留该结果。照片按检查项或整改轮次关联，每轮都能独立回看。

## 开发与验收

按门店和账号、闭店检查、整改与跨班、店长复核、总部看板的顺序实现。优先复用仓库现有逻辑与框架能力，常见的登录、参数校验、事务、迁移和 API 文档用已选组件。业务注释用中文，讲清责任转移、跨天归属、事务保护等容易误解的规则。完整约定见 [AGENTS.md](../AGENTS.md)。

| 验收用例 | 预期结果 |
| --- | --- |
| 提交全正常检查或含多项异常的检查 | 全正常时只完成检查。多个启用建单规则的异常项各生成一张单，检查项和原异常单可相互追溯。 |
| 重复生成或提交同一份检查 | 任务和异常均只生成一次，检查已交与异常未结可同时显示。 |
| 当班直接整改后由店长退回 | 退给实际提交人。下一班未收到交接时只有查看入口。 |
| 发起交接后两人同时尝试接手 | 确认前归原负责人，确认后只有一位目标班次员工接手成功，时间线只记一次，原负责人仅能查看。 |
| 退回后再交给下一班 | 交接和接手期间仍显示被退回的旧证据。新负责人补证后，把新轮次记为补改重提。 |
| 店长从旧页面通过或退回前一轮 | 请求被拒绝，最新轮次保持原状态。 |
| 访问其他门店的单据或附件 | 当前账号访问范围之外的读取和写入都被拒绝。 |
| 重新创建应用容器后查看已关闭异常 | 检查照和每轮整改照仍从 MinIO 读取，图片归属与历史记录一致。 |
| 跨午夜接手并关单 | 总部按原营业日查到完整记录，待办随新班次更新。 |

后续开店检查和日常巡检可以沿用检查模板、任务和整改流程。需要 AI 时，先从已完成事项和未结异常生成交接摘要草稿，交由店员确认后提交。
