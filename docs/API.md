# 首条闭店流程的前后端接口

本轮用演示门店、班次和账户数据，验证「提交闭店检查 → 当班整改或跨班交接 → 店长退回或通过 → 总部追溯」。双方以本文为联调依据。字段、状态或路径需要调整时，先在两个开发聊天中沟通，由联调方同步此文档。

## 公共约定

- 同源使用 `/api`，本地默认前端端口 5173 和后端端口 8080。列表用 JSON 对象返回，文件上传用 multipart。ID 都是字符串。日期为 `YYYY-MM-DD`，操作时间和截止时间为带偏移的 ISO 8601 时间。
- 写操作携带 `/api/csrf` 返回的 CSRF 请求头。`401` 表示需登录，`403` 表示权限不足，`404` 表示记录不可见或不存在，`409` 表示业务状态已变更，`400` 表示输入无效。错误响应至少有 `message`，失败后可重新读取数据。
- 检查、异常和已绑定照片按组织与门店范围读取。待绑定照片仅上传人可读。提交、接手和复核另按角色、班次、负责人及单据状态授权。前端根据 API 的 `allowedActions` 展示按钮。每次成功操作后刷新详情与工作台数据。
- 工作台默认使用当前营业日。选择历史日期时检查记录仍按原营业日查，当前工作台同时提供未结的跨班事项。

## 账户和工作台

| 接口 | 说明 |
| --- | --- |
| `GET /api/csrf` | 返回 `{headerName, token}`。首次进入、登录后和退出后重新获取。 |
| `POST /api/session` | 用 `application/x-www-form-urlencoded` 提交 `username`、`password`，成功返回 204。 |
| `GET /api/session` | 当前账户 `{id, username, displayName, role}`，角色 `HQ`、`MANAGER`、`STAFF`。 |
| `DELETE /api/session` | 退出，成功返回 204。 |
| `GET /api/workspace?businessDate=YYYY-MM-DD` | 返回 `{businessDate, stores, inspections, issues}`。`stores` 每项 `{id, name}`。查询参数可省略。 |

演示账号由后端演示配置加载，账号名为 `hq`、`manager`、`night`、`morning`。演示密码从本地环境变量读取。

## 闭店检查与附件

检查列表项 `InspectionSummary`：
`{id, storeId, storeName, businessDate, shiftName, title, dueAt, status, submittedAt, allowedActions}`。
检查状态为 `PENDING`、`OVERDUE` 或 `SUBMITTED`。有 `SUBMIT` 时可以填报。

| 接口 | 请求与响应 |
| --- | --- |
| `GET /api/inspections/{id}` | 返回 `InspectionSummary` 的全部字段和 `items`。检查项 `{id, title, area, createsIssue, requiresPhotoOnFailure, result, note, attachmentId, issueId}`。未填的结果为空。 |
| `POST /api/inspections/{id}/submit` | 请求 `{items: [{itemId, result, note, attachmentId}]}`。结果 `PASS` 或 `FAIL`。返回提交后的详情，异常项包含生成的 `issueId`。 |
| `POST /api/attachments` | multipart 字段 `storeId` 和 `file`。返回 `{id, fileName, contentType, size}`。 |
| `GET /api/attachments/{id}/content` | 返回鉴权后的文件内容。 |

## 异常整改

异常列表项 `IssueSummary`：
`{id, code, title, storeId, storeName, businessDate, status, assignee, reworkRequired, allowedActions}`。
人员摘要 `Actor` 为 `{id, displayName}`。状态为 `IN_PROGRESS`、`AWAITING_ACCEPTANCE`、`AWAITING_REVIEW`、`CLOSED`。

异常详情在 `IssueSummary` 之外增加以下字段：

- `inspection: {id, itemId, itemTitle}`。
- `found: {note, attachmentId, by, at}`，其中 `by` 为 `Actor`。
- `handover: {id, targetShiftId, targetShiftName, done, next, requestedBy, requestedAt, acceptedBy, acceptedAt}` 或空。`handoverTargets` 每项 `{id, name}`。
- `attempts` 每项 `{id, sequence, note, attachmentId, submittedBy, submittedAt, review}`，`review` 为空或 `{decision, reason, reviewedBy, reviewedAt}`。决议为 `APPROVE` 或 `RETURN`。
- `timeline` 每项 `{type, by, at, note}`，事件类型 `CREATED`、`HANDOVER_REQUESTED`、`HANDOVER_ACCEPTED`、`FIX_SUBMITTED`、`FIX_RESUBMITTED`、`RETURNED`、`CLOSED`。
- `allowedActions` 使用 `HANDOVER`、`ACCEPT`、`SUBMIT_FIX`、`REVIEW`。`reworkRequired` 在退回后的交接及接手期间继续为真，新增一轮整改后恢复为假。

| 接口 | 请求与响应 |
| --- | --- |
| `GET /api/issues/{id}` | 返回异常详情。 |
| `POST /api/issues/{id}/handovers` | `{targetShiftId, done, next}`。原负责人继续保留，状态更新为待接手。 |
| `POST /api/issues/{id}/handovers/{handoverId}/accept` | 按交接 ID 确认接手。成功后责任转给当前店员。 |
| `POST /api/issues/{id}/attempts` | `{note, attachmentId}`。新建一轮整改并进入待复核。 |
| `POST /api/issues/{id}/attempts/{attemptId}/review` | `{decision, reason}`。退回须填理由并退给本轮提交人，通过则关单。 |

异常写接口统一返回最新详情。后端对重复和并发操作保护状态与时间线，旧的交接或整改轮次无法操作新一轮。
