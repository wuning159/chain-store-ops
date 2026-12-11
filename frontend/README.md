# 巡班前端

一个 Vue Web 工程提供总部、店长和店员工作台。登录后进入当前账号对应的工作台，按接口返回的可执行操作显示提交、接手和复核按钮。页面和交互以已验收的闭店原型为依据。

## 启动与构建

使用 Node.js 24，并在 `frontend/` 下启动开发服务。

~~~sh
npm ci
npm run dev
~~~

本地默认地址为 `http://localhost:5173`，以终端输出为准。Vite 将 `/api` 代理到 `http://127.0.0.1:8080`。接其他后端时，在 `frontend/.env.local` 填入 `CHAIN_STORE_API_TARGET=http://127.0.0.1:8080` 并替换为实际地址，重启前端。

后端应先按[运行说明](../backend/README.md)启动，开启 `demo` 配置后可以使用 `hq`、`manager`、`night` 和 `morning` 登录。

店员填写检查时可以看到本机草稿保存状态。断网时已打开的检查可以继续填写及选图。联网后可上传本机照片，刷新后的草稿恢复以当前账号和检查权限为准。客户端照片限制与验收见 [Slice 3](../docs/plans/03-inspection-drafts-and-photo-compression.md)。

~~~sh
npm run build
npm test
~~~

构建执行 TypeScript 检查并输出到 `dist/`。测试使用本机 Chrome 和独立的 API 响应，覆盖闭店交接、退回补改、总部追溯以及会话过期后重新登录。使用真实 PostgreSQL 和 MinIO 验证时，按[项目说明](../README.md#本地开发)启动前后端，再按其中的演示流程走查。
