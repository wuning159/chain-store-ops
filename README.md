# 巡班

餐饮连锁门店的闭店检查、跨班交接和整改复核。

[English](./README_EN.md) · [本地试用](#本地开发) · [开发文档](#开发者文档)

北街店晚班发现后门门垫翘边，放了警示牌后交给早班。店长打开同一张异常单，就能看到谁接了班、做了什么，以及整改前后的照片。

<p align="center">
  <img src="./docs/images/shift-handover.png" width="320" alt="早班店员的异常单显示待接手、晚班已处理事项和下一步，以及确认接手按钮">
  <img src="./docs/images/manager-review.png" width="320" alt="店长的异常单显示已接手、发现照与补改照对比，以及退回补改和通过并关单按钮">
</p>

*早班接手与店长复核界面，使用北街店演示数据与照片。*

## 一张异常单，两班接力

| 角色 | 在巡班里做什么 |
| --- | --- |
| **店员** | 闭店时标记异常、拍照；当班能修就直接提报。交给下一班时写清已做事项和下一步，接班员工确认后才转移责任。 |
| **店长** | 对照现场照和整改照。需补改时写明原因，原提交人在同一张单上补证重提。之前的照片和退回原因仍可回看。 |
| **总部** | 按店查闭店检查是否已交、异常是否还开着。跨天关单后，交接、整改和复核仍归原营业日。 |

<details>
<summary>查看总部按营业日追溯的界面</summary>

![总部看板分别显示北街店的检查提交状态和门垫异常的关单状态](./docs/images/hq-workspace.png)

</details>

## 本地开发

准备 Java 21、Node.js 24、PostgreSQL 18 和 MinIO 私有桶。从源码启动，演示模式会预置北街店、班次、闭店检查表和账号。

```sh
git clone https://github.com/wuning159/chain-store-ops.git
cd chain-store-ops
```

1. 按[后端启动说明](./backend/README.md#本机启动)准备演示库，配置存储与演示密码，再启动后端。
2. 在仓库根目录另开终端启动前端。

   ```sh
   cd frontend
   npm ci
   npm run dev
   ```

3. 打开 [localhost:5173](http://localhost:5173)。用 `night` 提交闭店检查并交接，切到 `morning` 接手、提交整改，再用 `manager` 退回或关单。`hq` 能按原营业日追溯。四个账号使用本机配置的 `CHAINSTORE_DEMO_PASSWORD`。

## 开发者文档

[架构与业务规则](./docs/DEVELOPMENT.md) · [API 契约](./docs/API.md) · [后端配置与测试](./backend/README.md) · [前端构建与测试](./frontend/README.md)

前后端独立构建。后端使用 Java 21、Spring Boot、MyBatis-Plus 和 PostgreSQL，前端使用 Vue 3、TypeScript 和 Vite。照片保存在 MinIO 私有桶。
