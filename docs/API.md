# 门店运营接口

开店检查、营业中巡检和闭店检查共用模板、派单、填报和异常处理接口。发现异常后，可当班整改或交给下一班，店长复核，总部按营业日追溯。前后端按本文同步字段、状态与路径。

## 门店与用户管理

`GET /api/session` 返回 `canManage` 与 `mustChangePassword`。临时密码登录后可读会话、获取 CSRF、改密或退出。`POST /api/session/password` 接收 `{currentPassword,newPassword}`，成功返回 `204`，需重新登录。新密码至少 10 个字符，UTF-8 长度不超过 72 字节。

| 接口 | 请求和响应 |
| --- | --- |
| `GET /api/admin` | 有管理权限的总部账号读取本组织的 `{stores,shifts,users,groups}`。片区项为 `{id,name,storeIds}`。用户含 `id`、`username`、`displayName`、`role`、`storeId`、`shiftIds`、`enabled`、`canManage`、`groupId` |
| `POST /api/admin/stores`、`PUT /api/admin/stores/{id}` | `{name,zoneId,businessDayStart}` |
| `POST /api/admin/store-groups`、`PUT /api/admin/store-groups/{id}` | `{name,storeIds}`。传提交后的完整成员名单。门店已在其他片区时返回 `409` |
| `POST /api/admin/stores/{id}/shifts`、`PUT /api/admin/stores/{id}/shifts/{shiftId}` | `{name,startsAt,endsAt}`，时间使用本地 `HH:mm` |
| `POST /api/admin/users` | `{username,displayName,role,storeId,shiftIds,password,canManage,groupId}`，初始密码登录后必须修改 |
| `PUT /api/admin/users/{id}` | `{displayName,role,storeId,shiftIds,enabled,canManage,groupId}`。总部和督导的 `storeId` 为空。仅店员分配班次，仅督导分配 `groupId` |
| `POST /api/admin/users/{id}/password` | `{password}`，使原会话失效并要求首次登录改密 |
| `POST /api/issues/{id}/reassignments` | 本店店长提交 `{accountId,shiftId,note}`，成功返回异常详情。可转派时，详情提供 `REASSIGN` 和候选 `reassignmentTargets` |

管理接口写入成功返回 `204`。需要处理未结事项或补足班次、店长人员时返回 `409`。店长转派待接手的异常会取消原交接，详情中的该条交接带 `cancelledAt`，时间线记录 `REASSIGNED`。

## 检查模板与计划

总部查看组织内计划，督导查看片区内门店的计划。模板由组织共享，总部负责维护。督导的计划写入使用批量接口，原写接口继续限总部。

| 接口 | 请求和响应 |
| --- | --- |
| `GET /api/planning` | `{stores,shifts,templates,plans,exemptions,groups}`。门店返回 `id`、`name`、`businessDate`，班次返回 `id`、`storeId`、`name`，片区返回 `id`、`name`、`storeIds` |
| `POST /api/planning/templates` | `{title,items}`，创建模板和版本 1 |
| `PUT /api/planning/templates/{id}` | `{title,items,expectedVersion}`，发布新版本，编辑基线过期返回 `409` |
| `POST /api/planning/plans` | `{templateId,templateVersion,storeId,shiftId,startsOn,inspectionType,rounds,frequency,weekdays,monthDay}`，发布计划，开始日期不得早于门店当前营业日 |
| `PUT /api/planning/plans/{id}/version` | `{templateVersion}`，为同一模板安排下一营业日生效的版本 |
| `POST /api/planning/plans/batch` | `{groupId,plans}`。使用同一模板版本、检查类型、周期和轮次，每店指定自己的 `storeId`、`shiftId` 和 `startsOn` |
| `PUT /api/planning/plans/batch/version` | `{groupId,templateId,templateVersion,targets:[{planId,expectedVersion,expectedRevisionStartsOn}]}`。每个目标须为片区内使用该模板的计划 |
| `POST /api/planning/plans/{id}/stop` | 停止后续营业日下发，保留已下发任务 |
| `PUT /api/planning/stores/{storeId}/exemptions/{businessDate}` | `{kind}`，登记或更新停业／免检。允许当前及未来营业日 |
| `DELETE /api/planning/stores/{storeId}/exemptions/{businessDate}` | 撤销尚未进行派单计算的未来营业日的停业／免检，无请求体 |

模板列表提供最新 `version`、`title` 和 `items`。模板项包含 `title`、`area`、`createsIssue`、`requiresPhotoOnFailure` 和下列规则。发布模板和创建新版使用同样的字段。

| 模板项规则 | 含义 |
| --- | --- |
| `inputType` | `PASS_FAIL` 为正常／异常，省略时沿用该类型。`NUMERIC` 为数值读数，须设置 `createsIssue: true`。 |
| `unit`, `minValue`, `maxValue` | 数值项单位 1 至 16 字符，至少提供一个阈值。双边阈值允许相等。阈值用普通十进制字符串，支持负值，最多 9 位整数和 3 位小数。正常／异常项省略这些字段或传 `null`。 |
| `allowNotApplicable` | 启用不适用，默认 `false`。 |
| `severity` | `NORMAL`（一般）、`HIGH`（较高）、`CRITICAL`（严重），默认 `NORMAL`。 |
| `issueSlaHours` | 从建单时刻开始计算的实际小时数，为 1 至 720 的整数。省略或传 `null` 时沿用全局异常时限。关闭异常建单时等级使用 `NORMAL` 且该字段为空。 |

计划列表提供 `id`、`storeId`、`shiftId`、`templateId`、`title`、`version`、`startsOn`、`revisionStartsOn`、`endsBefore` 和 `inspectionType`。`version` 与 `revisionStartsOn` 对应计划有效期内最新安排的版本及其生效日，`endsBefore` 为首个停止下发的营业日。预置演示计划的 `templateId` 为空。

`inspectionType` 为 `OPENING`（开店）、`ROUTINE`（营业中巡检）或 `CLOSING`（闭店）。创建计划时省略该字段则按闭店计划处理。营业中巡检的 `rounds` 为 1 至 12 个 `{name,startsAt,endsAt}`，名称在计划内唯一，时间使用门店本地 `HH:mm`。时间窗口在一个营业日内且互不重叠。计划列表返回 `rounds`，开店和闭店计划返回空数组。写入成功返回 `204`。同一模板、门店、班次和检查类型的生效日期重叠时返回 `409`。

`frequency` 为 `DAILY`、`WEEKLY` 或 `MONTHLY`，默认 `DAILY`。`WEEKLY` 要求传入不重复的 `weekdays` 数组，周一为 1，周日为 7，例如 `[1,4]`。`MONTHLY` 要求传入 1 至 31 的 `monthDay`，当月无该日则跳过。未使用的 `weekdays` 可省略或传空数组，未使用的 `monthDay` 可省略或传 `null`。计划列表始终返回这三个字段，`weekdays` 按 ISO 序号排序，未使用的 `monthDay` 为 `null`。

`exemptions` 含各店当前及未来营业日的 `{storeId,businessDate,kind}`。`kind` 为 `CLOSED`（停业）或 `EXEMPT`（免检）。两种记录都跳过该店该营业日尚未派发的全部计划检查及巡检轮次。已派出的检查继续执行和统计。写操作成功返回 `204`。试图修改过去日期、撤销当前营业日或撤销已计算派单的营业日时返回 `400`。访问其他组织的门店返回 `404`。

批量接口接受 1 至 50 项，返回 `{plans:[{planId,storeId,effectiveOn}]}`，任一目标校验失败时全批回滚。换版最早从门店下一营业日生效，同时避开计划开始前和已经计算派单的营业日。已安排同一目标版本时返回原生效日，其他过期基线返回 `409`。

## 异常跟进

总部和店长通过 `GET /api/follow-up` 查询跨营业日未结异常。支持可选的 `storeId`、`status`（`AWAITING_ACCEPTANCE`、`IN_PROGRESS` 或 `AWAITING_REVIEW`）、`overdueOnly`（默认 `false`）和 `page`（从 1 开始）。总部访问所属组织，店长访问本店。列表按截止时间升序排列，每页 30 项。

返回 `{asOf,stores,issues,total,page,pageSize}`。`stores` 包含可见门店的 `storeId`、`storeName`、`storeZoneId`、`openCount`、`overdueCount`、`awaitingAcceptance`、`inProgress`、`awaitingReview` 和 `maxOverdueMinutes`。汇总覆盖所有可见门店，列表筛选和分页只影响 `issues` 与 `total`。`issues` 每项为 `{id,code,source,title,storeId,storeName,storeZoneId,businessDate,status,severity,assignee,dueAt,overdue,overdueMinutes}`。

跟进列表、`IssueSummary` 和详情均返回来源 `source`（`INSPECTION` 或 `AD_HOC`）、`storeZoneId`、`severity`、`dueAt`、`overdue` 和 `overdueMinutes`。`INSPECTION` 表示检查发现，涵盖计划检查与专项抽检。`AD_HOC` 表示随手报。等级和截止时间在建单时确定。随手报及历史异常的默认等级为 `NORMAL`。汇总与列表的分钟数按实际超过截止的整分钟计算。到达截止时刻仍算按时，关单后不计超时。

本店店长通过 `POST /api/issues/{id}/follow-ups` 提交 `{note}`。在开放的异常单中，`allowedActions` 包含 `FOLLOW_UP`。成功返回最新异常详情，时间线新增 `FOLLOW_UP_NOTED`，保留原负责人、状态和截止时间。异常已关闭时返回 `409`。

## 站内消息

店员和店长可读取自己的站内消息，范围限当前门店。消息类型为 `HANDOVER_REQUESTED`、`REVIEW_REQUESTED`、`FIX_RETURNED`、`ISSUE_CLOSED`、`REASSIGNED`、`ISSUE_OVERDUE`、`REPORT_ASSIGNED`（店长上报后通知初始负责人）或 `ISSUE_ESCALATED`（未结异常超过原截止时间和配置的升级延时，仅发给本店启用的店长）。

| 接口 | 请求和响应 |
| --- | --- |
| `GET /api/notifications` | 可选 `unreadOnly`（默认 `false`）、`page`（从 1 开始）。返回 `{items,unreadCount,total,page,pageSize}`，每页 30 条 |
| `GET /api/notifications/unread-count` | 返回当前接收人的 `{unreadCount}` |
| `POST /api/notifications/{id}/read` | 将当前可见的一条消息标记为已读，重复调用保留首次已读时间，返回 `204` |
| `POST /api/notifications/read-all` | 将当前门店的个人未读消息全部标记为已读，返回 `204` |

`items` 每项为 `{id,kind,issueId,issueCode,issueTitle,storeName,storeZoneId,createdAt,readAt}`。`id` 是字符串。未读数包含当前门店所有未读消息，列表筛选和分页只影响 `items` 与 `total`。

## 外部通知

部署配置允许外发 `HANDOVER_REQUESTED`、`REVIEW_REQUESTED`、`FIX_RETURNED`、`ISSUE_OVERDUE` 和 `ISSUE_ESCALATED`，按目标订阅和组织、门店归属进行路由。企业微信、钉钉和飞书提供群文本。通用 `WEBHOOK` 目标接收 HTTPS `POST`，请求体为 UTF-8 JSON。

| 字段 | 内容 |
| --- | --- |
| `deliveryId` | 投递 ID，同一投递的重试沿用该值 |
| `kind` | 目标订阅的事件类型 |
| `issueId`、`issueCode` | 异常 ID 和可显示的异常编号 |
| `storeName` | 异常所属门店 |
| `occurredAt`、`dueAt` | 事件触发时间及异常原处理截止时间，均为 ISO 8601 时间 |

`X-Chainstore-Delivery-Id` 与请求体中的 `deliveryId` 相同，`X-Chainstore-Timestamp` 为签名时刻的 Unix 秒，`X-Chainstore-Signature` 为 `sha256=` 加小写十六进制 HMAC-SHA256。计算 HMAC 时使用 UTF-8 密钥，对时间戳字节、一个 LF 和原始请求体依序签名。接收方校验时间窗口和签名后，用 `deliveryId` 幂等处理。重试复用投递 ID 和请求体，使用新的签名时刻。

通用 Webhook 返回 `2xx` 表示接收成功。请求超时、连接失败、HTTP `408`、`429`、`5xx` 以及企业微信 `45009`、钉钉 `130101`、飞书 `11232` 业务频控码可重试。首次失败后依次间隔 1、5、15、60 分钟，最多 5 次完成的尝试。外发配置与平台要求见 [部署说明](./DEVELOPMENT.md#配置外部通知与超时升级)。

## 门店周报

总部和店长通过 `GET /api/reports/weekly` 查看周报。可选参数为 `weekStart`（周内任意 `YYYY-MM-DD` 日期）和 `storeId`。后端将日期对齐该周周一。省略日期时使用所选门店的当前营业周，总部未选择门店时使用第一家可见门店的营业周。结果中的 `weekEnd` 为周日。

返回 `{weekStart,weekEnd,asOf,stores,summary,byStore,daily,recurring}`。`stores` 列出可见门店 `{id,name}`，`byStore` 每项为 `{storeId,storeName,stats}`，`daily` 包含七天的 `{date,stats}`。`summary` 和 `stats` 均含 `onTimeCount,lateCount,missedCount,pendingCount,issueCount,openIssueCount`，按检查单原营业日归集。另含 `adHocIssueCount`（随手报总数）、`openAdHocIssueCount`（其中当前未结数），按上报时的门店营业日归集。

`recurring` 每项为 `{title,area,occurrences,affectedStores,openCount,latestIssueId}`，按同名同区域的计划检查项统计重复异常。仅返回出现两次及以上的前十组。报告按当前状态统计，未到期检查与逾期未交分别计数，补交记录仍归原周。按周期或免检日期跳过的检查不产生任务，也不进入完成率分母。完成率分母为 `onTimeCount + lateCount + missedCount`。专项抽检和关联异常通过原单追溯，周报及导出只计计划检查与随手报各自的统计项。

`GET /api/reports/weekly/export` 接受相同的 `weekStart`、`storeId`，并要求 `format=csv` 或 `format=xlsx`。成功以附件返回文件，沿用周报权限。以下载时的 `asOf` 生成总计、按店、逐日和重复问题。完成率分子为按时与迟交之和，无分母时留空。随手报单列总数与未结数。CSV 使用带 BOM 的 UTF-8，按「记录类型」区分四组。Excel 将四组放入独立工作表，计数与完成率为数字单元格。外部文本按字面导出。 [周报导出口径](./plans/08-issue-archive-and-exports.md#周报-csv-与-excel)

## 异常档案与整改报告

总部访问本组织，店长访问本店，督导和店员访问档案或报告返回 `403`。门店或异常单不存在或超出可见范围时返回 `404`。

| 接口 | 请求和响应 |
| --- | --- |
| `GET /api/issue-archive` | 可选 `storeId`、`from`、`through`、`status`、`source`、`severity`、`q`、`page`。开始和结束均是原营业日，包含边界。`q` 对编号、标题、区域做字面包含检索，最多 80 字符。`page` 默认 1，每页 30 条。 |
| `POST /api/issue-archive/report` | `{issueIds:[...]}`，数组须含 1 至 10 个不同的 ID，沿用同源 CSRF。返回 `{asOf,issues}`，`issues` 是按提交顺序排列的 `IssueDetail`。批次内全部单据需可见。 |

档案响应为 `{stores,issues,total,page,pageSize}`。`stores` 提供可见门店的 `{id,name}`。`issues` 每项为 `{id,code,title,area,storeId,storeName,storeZoneId,businessDate,foundAt,status,source,severity}`，按原营业日、发现时刻、单据 ID 倒序。状态、来源和等级沿用异常详情的枚举。报告中的现场照及整改照仍通过附件鉴权接口读取。

## 公共约定

- 同源使用 `/api`，本地默认前端端口 5173 和后端端口 8080。列表用 JSON 对象返回，文件上传用 multipart。ID 都是字符串。日期为 `YYYY-MM-DD`，操作时间和截止时间为带偏移的 ISO 8601 时间。
- Compose 由 Caddy 在同一 Web 地址转发 `/api`，默认入口为 `http://localhost:8080`。Session 与 CSRF 请求方式相同，HTTPS 配置见 [Compose 部署指南](./DEVELOPMENT.md#docker-compose-部署)。
- 写操作携带 `/api/csrf` 返回的 CSRF 请求头。`401` 表示需登录，`403` 表示权限不足，`404` 表示记录不可见或不存在，`409` 表示业务状态已变更，`400` 表示输入无效。错误响应至少有 `message`，失败后可重新读取数据。
- 检查、异常和已绑定照片按组织与门店范围读取。待绑定照片仅上传人可读。提交、接手和复核另按角色、班次、负责人及单据状态授权。前端根据 API 的 `allowedActions` 展示按钮。每次成功操作后刷新详情与工作台数据。
- 工作台默认使用当前营业日。选择历史日期时检查记录仍按原营业日查，当前工作台同时提供未结的跨班事项。

## 账户和工作台

| 接口 | 说明 |
| --- | --- |
| `GET /api/csrf` | 返回 `{headerName, token}`。首次进入、登录后和退出后重新获取。 |
| `POST /api/session` | 用 `application/x-www-form-urlencoded` 提交 `username`、`password`，成功返回 204。 |
| `GET /api/session` | 当前账户 `{id, username, displayName, role, canManage, mustChangePassword}`，角色 `HQ`、`SUPERVISOR`、`MANAGER`、`STAFF`。 |
| `DELETE /api/session` | 退出，成功返回 204。 |
| `GET /api/workspace?businessDate=YYYY-MM-DD` | 返回 `{businessDate, stores, inspections, issues}`。`stores` 每项 `{id, name}`。查询参数可省略。 |

演示账号由后端演示配置加载，账号名为 `hq`、`manager`、`night`、`morning`。演示密码从本地环境变量读取。

## 检查任务与附件

检查列表项 `InspectionSummary` 包含 `{id, storeId, storeName, storeZoneId, businessDate, shiftName, title, dueAt, status, submittedAt, allowedActions, inspectionType, roundNumber, roundName, availableAt}`。
营业中巡检按轮次提供 `roundName` 和 `availableAt`。开闭店检查的这两个字段为空，`roundNumber` 为 1。开店检查截止于执行班次开始时，闭店检查截止于班次结束时。检查状态为 `UPCOMING`、`PENDING`、`OVERDUE` 或 `SUBMITTED`。有 `SUBMIT` 时可以填报，轮次尚未开放时提交返回 `409`。

| 接口 | 请求与响应 |
| --- | --- |
| `GET /api/inspections/{id}` | 返回 `InspectionSummary` 的全部字段和 `items`。每项含模板项规则及 `{id,result,note,attachmentId,issueId,reading}`。未填写的结果和读数为 `null`。 |
| `POST /api/inspections/{id}/submit` | 请求 `{items:[{itemId,result,note,attachmentId,reading}]}`。服务端按已派快照校验并返回提交后的详情，生成异常的项返回 `issueId`。 |
| `POST /api/attachments` | multipart 字段 `storeId` 和 `file`。返回 `{id, fileName, contentType, size}`。 |
| `GET /api/attachments/{id}/content` | 返回鉴权后的文件内容。 |

提交时应包含所有检查项，每项一次。正常／异常项传 `result: PASS` 或 `FAIL`，读数留空。数值项填 `reading` 十进制字符串，`result` 省略或传 `null`。服务端按含边界的阈值判定 `PASS` 或 `FAIL`。异常项均须提交说明，按 `requiresPhotoOnFailure` 校验照片。允许不适用的项可传 `result: NOT_APPLICABLE` 和非空 `note`，读数及照片须为空。旧格式的 `PASS` 或 `FAIL` 请求可继续提交原有检查。

后台任务领取超过保留期的未绑定照片后，查看或在检查、整改中提交该附件 ID 均返回 `404`，调用方可重新上传。已经绑定到业务记录的照片沿用现有读取规则。

Web 端压缩后仍使用相同的 multipart 上传接口。检查草稿保存在本机浏览器，提交只引用已上传的附件 ID。

### 到店专项抽检

| 接口 | 请求与响应 |
| --- | --- |
| `GET /api/spot-inspections/options?storeId=...` | 在督导片区内查询门店，返回 `{targets}`，候选结构与随手报一致。模板来自计划概览。 |
| `POST /api/spot-inspections` | `{requestId,storeId,templateId,templateVersion,accountId,shiftId}`，创建或重放抽检，返回 `InspectionDetail`。 |

专项抽检的 `inspectionType` 为 `SPOT`。`requestId` 使用 UUID，同一内容可重试。服务端快照模板版本，将检查归入发起时的门店营业日，下一营业日切换时到期。仅发起督导有提交资格。用原检查提交接口校验阈值及照片，生成的异常由指定店员处理，发现人保留督导。选择的责任人员已失去资格时返回 `409`。

## 异常整改

### 随手报入口

| 接口 | 请求与响应 |
| --- | --- |
| `GET /api/issues/report-targets` | 返回 `{storeId,targets:[{accountId,displayName,shiftId,shiftName}]}`。店员只看自己可用的班次，店长看本店可处理的店员及班次。 |
| `POST /api/issues/reports` | 提交 `{requestId,title,area,note,attachmentId,accountId,shiftId}`，返回异常详情。标题、区域、说明分别限 120、80、2000 字符，均为必填。现场照可选，由上报人先通过附件接口上传。 |

两个入口均限店员和店长。门店、营业日和发现人取自服务端。一份表单使用一个 UUID 作为 `requestId`。同一发起人在本店重试相同内容返回该单的当前详情，更改内容重用该键返回 `409`。店长在本店上传现场照与上报，整改仍由单据当前有资格的店员提交。

### 单据和流转

异常列表项 `IssueSummary`：
`{id, code, source, title, storeId, storeName, storeZoneId, businessDate, status, severity, assignee, dueAt, overdue, overdueMinutes, reworkRequired, allowedActions}`。
人员摘要 `Actor` 为 `{id, displayName}`。状态为 `IN_PROGRESS`、`AWAITING_ACCEPTANCE`、`AWAITING_REVIEW`、`CLOSED`。

异常详情在 `IssueSummary` 之外增加以下字段：

- `inspection: {id,itemId,itemTitle,reading,unit,minValue,maxValue}` 供检查异常追溯当时的读数与阈值。普通检查异常的数值字段为空，随手报的整个 `inspection` 为 `null`。`area` 是发现区域。
- `found: {note, attachmentId, by, at}`，其中 `by` 为 `Actor`。
- `handover: {id, targetShiftId, targetShiftName, done, next, requestedBy, requestedAt, acceptedBy, acceptedAt}` 或空。`handoverTargets` 每项 `{id, name}`。
- `attempts` 每项 `{id, sequence, note, attachmentId, submittedBy, submittedAt, review}`，`review` 为空或 `{decision, reason, reviewedBy, reviewedAt}`。决议为 `APPROVE` 或 `RETURN`。
- `timeline` 每项 `{type, by, at, note}`，事件类型 `CREATED`、`HANDOVER_REQUESTED`、`HANDOVER_ACCEPTED`、`FIX_SUBMITTED`、`FIX_RESUBMITTED`、`RETURNED`、`CLOSED`、`REASSIGNED`、`FOLLOW_UP_NOTED`。
- `allowedActions` 使用 `HANDOVER`、`ACCEPT`、`SUBMIT_FIX`、`REVIEW`、`REASSIGN`、`FOLLOW_UP`。`reworkRequired` 在退回后的交接及接手期间继续为真，新增一轮整改后恢复为假。

| 接口 | 请求与响应 |
| --- | --- |
| `GET /api/issues/{id}` | 返回异常详情。 |
| `POST /api/issues/{id}/handovers` | `{targetShiftId, done, next}`。原负责人继续保留，状态更新为待接手。 |
| `POST /api/issues/{id}/handovers/{handoverId}/accept` | 按交接 ID 确认接手。成功后责任转给当前店员。 |
| `POST /api/issues/{id}/attempts` | `{note, attachmentId}`。新建一轮整改并进入待复核。 |
| `POST /api/issues/{id}/attempts/{attemptId}/review` | `{decision, reason}`。退回须填理由并退给本轮提交人，通过则关单。 |

异常写接口统一返回最新详情。后端对重复和并发操作保护状态与时间线，旧的交接或整改轮次无法操作新一轮。
