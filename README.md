<h1 align="center">
  <img src="./docs/images/xunban-banner.png" alt="巡班" width="100%">
</h1>

<p align="center"><strong>连锁门店运营系统</strong><br>门店管理 · 每日检查 · 跨班整改</p>

<p align="center">
  <a href="./backend/README.md"><img src="https://img.shields.io/badge/Java-21-b65b30?style=flat" alt="Java 21"></a>
  <a href="./backend/pom.xml"><img src="https://img.shields.io/badge/Spring%20Boot-4.2-527b35?style=flat" alt="Spring Boot 4.2"></a>
  <a href="./frontend/README.md"><img src="https://img.shields.io/badge/Vue-3-28785c?style=flat" alt="Vue 3"></a>
  <a href="./docs/DEVELOPMENT.md"><img src="https://img.shields.io/badge/PostgreSQL-18-396682?style=flat" alt="PostgreSQL 18"></a>
</p>

<p align="center">
  <a href="./README_EN.md">English</a> ·
  <a href="#docker-compose-快速体验">本地试用</a> ·
  <a href="#流程演示">流程演示</a> ·
  <a href="#开发者文档">开发文档</a> ·
  <a href="#参与贡献">参与贡献</a>
</p>

## 项目简介

巡班帮助连锁门店管理日常检查和异常整改。总部按营业日查看各店的执行进度。对检查中发现的问题，店员可以当班处理，也可以交给下一班继续跟进，直到店长复核关单。

当前覆盖餐饮门店的开店检查、营业中巡检和闭店检查。总部可以建店、配人，按日、周或月下发检查，也可登记门店停业或免检。门店执行检查、记录异常并提交整改。项目附带演示门店和三种角色的账号，可从源码运行。

## 角色与工作台

| 工作台 | 日常操作 |
| --- | --- |
| **总部** | 按门店和班次下发检查计划，查看超时积压，并在周报中比较各店的漏检、迟交和重复问题。获授权的总部账号还可建店、配班、管理成员账号。 |
| **区域督导** | 查看本片区门店的检查和异常，按片区批量发布计划或换版，到店发起并填写专项抽检。 |
| **店长** | 对照照片复核关单或退回补改，在原单转派或记录跟进。通过站内消息接收待复核和超时提醒，按周查看本店检查。 |
| **店员** | 按班次完成检查表，记录现场情况，通过站内消息接收交接、转派和复核结果。 |

## Docker Compose 快速体验

安装 Docker Engine 和 Docker Compose 2.24.4 或更新版本。在仓库根目录执行以下命令。

```sh
cp .env.demo.example .env
# PowerShell 使用 Copy-Item .env.demo.example .env。填入 .env 中留空的密码。
docker compose -f compose.yml -f compose.demo.yml up -d --build --wait
```

打开 <http://localhost:8080>。`night`、`morning`、`manager`、`hq` 共用 `CHAINSTORE_DEMO_PASSWORD`，可按下方流程体验北街店。演示入口仅绑定本机，数据卷与正式部署独立。首次拉取镜像和构建所需时间取决于网络和机器。

正式部署使用 `.env.example`，填写各项强口令和初始管理员密码后执行 `docker compose up -d --build --wait`。HTTPS、外部对象存储及备份见 [Compose 部署指南](./docs/DEVELOPMENT.md#docker-compose-部署)。

## 本地开发

准备 Java 21、Node.js 24、PostgreSQL 18 和 MinIO 私有桶。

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

3. 打开 Vite 打印的地址，默认是 [localhost:5173](http://localhost:5173)。演示账号为晚班 `night`、早班 `morning`、店长 `manager` 和总部 `hq`，密码使用本机配置的 `CHAINSTORE_DEMO_PASSWORD`。

### 给新店发一份检查

1. 用 `hq` 登录，在「门店与账号」新增门店，设置营业日切换时间，配置班次并为店员开通账号。
2. 在「检查计划」新建模板，为检查项设置异常建单和拍照规则。选择检查类型、门店、班次、开始营业日和周期后发布。可每日执行、每周指定星期或每月指定日期。当日生效且应做的检查会立即派发。
3. 新店店员用临时密码登录，改密后即可在工作台填报检查。

也可以用 `hq` 为演示门店的早班发布开店计划，再用 `morning` 登录填报。开店检查截止于执行班次开始时，闭店检查截止于班次结束时。两类检查共用模板、异常整改和店长复核。

选择「营业中巡检」可以在一份计划里设置多轮。店员在工作台按轮次查看开放和截止时间，到点提交。店长和总部按营业日查看各轮的执行进度。

总部可以为指定计划切换模板版本或停止下发。执行中的计划从下一营业日起变更，待生效的计划按原开始日期处理。已下发的检查保留原版本。

总部可在「门店与账号」维护片区并开通督导账号。总部和督导可按片区批量下发或换版，督导到店抽检发现的问题交给本店员工整改、店长复核。专项抽检可从原单追溯，周报完成率继续按计划检查计算。 [区域督导说明](./docs/plans/09-regional-supervision.md)

检查项可要求录入温度等数值，越界后自动判异常。总部可逐项允许「不适用」，并为异常设置等级和处理时限。店员选择不适用时填写原因，店长可在异常原单看到读数和截止时间。

使用自己的数据库部署时，先按[初始化管理员](./backend/README.md#初始化管理员)完成首次启动。

## 流程演示

北街店闭店时发现后门门垫翘边。晚班放好警示牌，在异常单上写明还需固定门垫。早班点「确认接手」后成为负责人，完成整改并上传照片。店长若退回，提交人可在原单补改重提，每轮的照片和退回原因都能回看。

<p align="center">
  <img src="./docs/images/shift-handover.png" width="320" alt="早班接手前查看晚班已处理事项和下一步">
  <img src="./docs/images/manager-review.png" width="320" alt="店长在同一张异常单上查看现场照、补改照和上次被退回的记录">
</p>

*早班接手与店长复核界面，使用演示数据。*

### 总部看板

即使早班在第二天才处理完，总部仍可按原营业日找到这次闭店检查，分别看到检查的提交状态和异常的处理结果。

![总部看板分别显示北街店的检查提交状态和门垫异常的关单状态](./docs/images/hq-workspace.png)

「异常跟进」汇总各店跨营业日的未结与超时异常。截止时间默认是建单后 24 小时，交接和转派沿用同一时限。

「消息」把交接、待复核、退回补改和超时提醒发给相关店员或店长，点开即可回到异常原单。

自托管可选开启超时升级和外部通知。异常超过原截止时间及升级延时后，店长在站内收到升级提醒，总部负责人可由通用 Webhook、企业微信、钉钉存量机器人或飞书群接收已订阅的提醒。 [配置说明](./docs/DEVELOPMENT.md#配置外部通知与超时升级)

营业中遇到设备故障、渗水等临时问题，店员或店长可从工作台「随手报」直接建单。店员可以自己接下，店长可以指定本店员工。现场照、交班记录和每轮整改都保存在同一张单上。

「检查计划」也可按门店登记停业或免检。系统跳过当天尚未派出的检查，保留已派任务。短月没有计划指定的日期时跳过当月。

「门店周报」按原营业日统计各店的按时提交、迟交和漏检，并列出重复出现的检查问题。周期或免检跳过的检查不计入完成率分母。随手报单列上报数和当前未结数。总部可切换到单店，店长可查看本店每日明细。

总部和店长可以按当前周次及门店下载周报 CSV 或 Excel，也可在「异常档案」检索历史异常。单条或批量整改报告附现场照、各轮整改照和复核时间线，可打印或另存 PDF。 [档案与导出说明](./docs/plans/08-issue-archive-and-exports.md)

## 开发者文档

[架构与业务规则](./docs/DEVELOPMENT.md) · [API 契约](./docs/API.md) · [后端配置与测试](./backend/README.md) · [前端构建与测试](./frontend/README.md)

前后端独立构建。后端使用 Java 21、Spring Boot、MyBatis-Plus 和 PostgreSQL，前端使用 Vue 3、TypeScript 和 Vite。照片保存在 MinIO 私有桶。

## 参与贡献

欢迎参与巡班的开发、测试和文档维护。

- 提交前可查阅环境准备、扩展位置和验证方式。 [贡献指南](./CONTRIBUTING.md)
- 使用模板报告问题或建议功能。 [提交 Issue](https://github.com/wuning159/chain-store-ops/issues/new/choose)
- 提交修复、测试或文档改动时，请在 PR 中说明改动和验证结果。 [提交 Pull Request](https://github.com/wuning159/chain-store-ops/pulls)
