<h1 align="center">巡班</h1>

<p align="center">面向连锁门店的运营系统，首版从餐饮闭店开始。</p>

<p align="center">
  <strong>简体中文</strong> · <a href="./README_EN.md">English</a>
  <br>
  <a href="#一张异常单怎么走完">业务流程</a> ·
  <a href="#本地开发">快速开始</a> ·
  <a href="#开发者文档">开发者文档</a>
</p>

晚班闭店发现问题，能当班处理就拍照提报，需要留到明天就交给早班确认接手。店长对照照片复核，总部按原营业日查看哪家店交了检查、哪些异常还在处理。

![巡班总部工作台，北街店的闭店检查显示已提交，门垫异常显示已关闭](./docs/images/hq-workspace.png)

*总部工作台截图，使用北街店演示数据。*

## 一张异常单怎么走完

北街店打烊时，晚班店员发现后门的门垫翘边。他在闭店检查里标记异常、拍下现场，提交检查后生成异常单 `YC-0042`。

1. **店员整改或交接。** 晚班能处理就当班提交整改照。需要早班继续处理时，写下已做的事和下一步。早班点「确认接手」后，责任才转到接手人。
2. **店长复核。** 早班固定门垫后提交说明和照片。店长发现还有边角没压牢，填写原因退回给本轮提交人。店员在原单补改重提，两轮照片都能回看。店长复核通过后关闭异常。
3. **总部查看进度。** 看板分别显示检查是否已提交、异常是否已关闭。即使第二天才关单，总部仍可按原营业日查到接手人、整改记录和复核结果。

## 本地开发

准备 **Java 21、Node.js 24、PostgreSQL 18 和 MinIO 私有桶**。当前版本可从源码启动，演示模式会加载预置门店、班次、检查模板和账号。

1. 获取源码。

   ```sh
   git clone https://github.com/wuning159/chain-store-ops.git
   cd chain-store-ops
   ```

2. 准备独立的演示数据库和私有桶，按[后端启动说明](./backend/README.md#本机启动)配置连接信息和演示密码并启动后端。文档提供 PowerShell 和 Bash 命令，API 默认监听本机 `8080`。
3. 在仓库根目录另开终端，启动前端。

   ```sh
   cd frontend
   npm ci
   npm run dev
   ```

4. 打开 Vite 打印的地址，默认是 [localhost:5173](http://localhost:5173)。依次用 `night`（晚班）、`morning`（早班）、`manager`（店长）、`hq`（总部）走一遍上面的流程。四个账号共用你配置的 `CHAINSTORE_DEMO_PASSWORD`。

## 开发者文档

前后端在同一个仓库里，独立运行和构建。后端使用 Java 21、Spring Boot、Spring Security、MyBatis-Plus 和 Flyway。前端使用 Vue 3、TypeScript 和 Vite。PostgreSQL 保存单据、时间线和照片归属，照片文件保存在 MinIO 私有桶。

| 文档 | 说明 |
| --- | --- |
| [开发文档](./docs/DEVELOPMENT.md) | 首版范围、营业日、交接与复核规则、部署和验收 |
| [API 契约](./docs/API.md) | 登录、闭店检查、异常整改、复核和附件 |
| [后端](./backend/README.md) | 环境变量、启动、打包和 PostgreSQL 测试 |
| [前端](./frontend/README.md) | API 代理、类型检查、构建和浏览器测试 |

首轮验收使用 PostgreSQL 18.7 跑过后端 11 项测试，并联调 MinIO 的照片上传与读取，重启 MinIO 后仍可读取原照片。前端使用独立的 API 测试数据在 Chrome 中验证了三角色流程和会话过期后的重新登录。
