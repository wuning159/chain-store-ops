<h1 align="center">
  <img src="./docs/images/xunban-banner.png" alt="Xunban" width="100%">
</h1>

<p align="center"><strong>Store operations for chains</strong><br>Store setup, daily checks, and issue resolution across shifts</p>

<p align="center">
  <a href="./backend/README.md"><img src="https://img.shields.io/badge/Java-21-b65b30?style=flat" alt="Java 21"></a>
  <a href="./backend/pom.xml"><img src="https://img.shields.io/badge/Spring%20Boot-4.2-527b35?style=flat" alt="Spring Boot 4.2"></a>
  <a href="./frontend/README.md"><img src="https://img.shields.io/badge/Vue-3-28785c?style=flat" alt="Vue 3"></a>
  <a href="./docs/DEVELOPMENT.md"><img src="https://img.shields.io/badge/PostgreSQL-18-396682?style=flat" alt="PostgreSQL 18"></a>
</p>

<p align="center">
  <a href="./README.md">简体中文</a> ·
  <a href="#try-with-docker-compose">Quick start</a> ·
  <a href="#workflow-example">Workflow example</a> ·
  <a href="#developer-docs">Developer docs</a> ·
  <a href="#contributing">Contributing</a>
</p>

## Overview

Xunban helps chain stores schedule and run checks. Headquarters configures stores, shifts, and accounts, then publishes daily, weekly, or monthly check plans using reusable templates. Store teams complete their checks and follow up on issues across shifts until the manager signs off.

The current workflow covers restaurant opening checks, in-service inspections, and closing checks. You can run it locally with a sample store and accounts for headquarters, store managers, and staff. The app interface is in Chinese.

## Workspaces

| Workspace | What you can do |
| --- | --- |
| **Headquarters** | Publish check plans, track overdue issues, and compare stores by missed checks, late submissions, and recurring issues. Authorized administrators can set up stores, shifts, and accounts. |
| **Regional supervisor** | Review checks and issues in the assigned region, publish plans or switch template versions in batches, and run one-off spot inspections. |
| **Store manager** | Review fixes, reassign issues, or add follow-up notes. Receive review and overdue reminders. See daily check results in the weekly report. |
| **Store staff** | Complete opening, in-service, and closing checks. Receive handovers, reassignments, and review results in the inbox. |

## Try with Docker Compose

Install Docker Engine and Docker Compose 2.24.4 or newer. Run these commands from the repository root.

```sh
cp .env.demo.example .env
# In PowerShell, use Copy-Item .env.demo.example .env. Fill in the blank passwords.
docker compose -f compose.yml -f compose.demo.yml up -d --build --wait
```

Open <http://localhost:8080>. Sign in as `night`, `morning`, `manager`, or `hq` with `CHAINSTORE_DEMO_PASSWORD` and follow the workflow below. The demo binds to the loopback interface and uses separate volumes from the self-hosted setup. Initial image downloads and builds depend on your network and machine.

For self-hosting, copy `.env.example` to `.env`, set strong credentials and the initial administrator password, then run `docker compose up -d --build --wait`. See the [Compose deployment guide](./docs/DEVELOPMENT.md#docker-compose-部署) for HTTPS, external object storage, and backups.

## Quick start

Prepare Java 21, Node.js 24, PostgreSQL 18, and a private MinIO bucket. Clone the repository.

```sh
git clone https://github.com/wuning159/chain-store-ops.git
cd chain-store-ops
```

Start the backend with a dedicated demo database and the `demo` profile. The setup guide includes PowerShell and Bash commands for configuring the database, storage credentials, and demo password. [Backend setup (中文)](./backend/README.md#本机启动)

From the repository root in a second terminal, start the frontend.

```sh
cd frontend
npm ci
npm run dev
```

Open the address printed by Vite, usually [localhost:5173](http://localhost:5173). Sign in as `night` or `morning` for store staff, `manager` for the store manager, or `hq` for headquarters. The demo accounts use the `CHAINSTORE_DEMO_PASSWORD` you set locally.

### Set up a new store and publish its first check

1. Sign in as `hq`. Open **Stores and accounts (门店与账号)** to create a store, add a shift, and create an employee account with a temporary password. The employee changes the password on first sign-in.
2. Open **Check plans (检查计划)**. Create a checklist template and choose a check type, store, shift, starting business date, and frequency. Run checks daily, on selected weekdays, or on a date each month. Checks due on the starting business date are issued immediately unless the store has a check exemption for that day.
3. Sign in as the new employee, change the temporary password, and submit the check from the workspace.

To try an opening check with the demo store, publish a plan for the morning shift as `hq`, then sign in as `morning` to submit it. Opening checks are due at the start of the assigned shift. Closing checks are due at its end. Both use the same templates, issue workflow, and manager review.

Select **In-service inspection (营业中巡检)** to schedule multiple rounds in one plan. Staff can see when each round opens and when it is due. Store managers and headquarters track each round by business date.

Headquarters can switch template versions or stop issuing checks. Changes to active plans take effect on the next business date. Future plans use their scheduled start date. Checks already issued retain their original items and version.

Headquarters administrators can group stores into regions and create regional supervisor accounts. Headquarters and supervisors can publish and update plans for stores in a region in one batch. Store staff address findings from spot inspections, and store managers review the fixes. Weekly completion rates continue to use scheduled checks. [Regional supervision design (中文)](./docs/plans/09-regional-supervision.md)

Checklist items can require a numeric reading, such as a freezer temperature. An out-of-range reading opens an issue. Headquarters can allow a reasoned N/A response, set an issue severity, and override the time allowed to resolve an issue on each item. Managers can see the original reading and deadline on the issue.

In **Check plans (检查计划)**, headquarters can record a store closure or a check exemption for a business date. The system skips checks awaiting dispatch and keeps the checks it already issued. A monthly plan skips months without the selected date.

To start with your own database, follow the instructions for creating your first headquarters administrator. [Initial administrator setup (中文)](./backend/README.md#初始化管理员)

## Workflow example

At the North Street restaurant, the closing crew photographs a loose mat and leaves instructions for the morning shift. The closing employee stays responsible until a morning employee accepts the handover. If the manager sends the first fix back, the employee submits a second photo on the same issue. Headquarters can trace both attempts under the original business date.

<p align="center">
  <img src="./docs/images/shift-handover.png" width="320" alt="A morning employee reads the closing shift’s notes and can accept the handover">
  <img src="./docs/images/manager-review.png" width="320" alt="The store manager compares the original and follow-up photos and can return or approve the fix">
</p>

*Handover and manager review screens with sample data and photos.*

### Headquarters dashboard

Headquarters can look up the closing check by its original business date even when a later shift closes the issue the next day.

![Headquarters dashboard showing the submitted closing check and the closed issue](./docs/images/hq-workspace.png)

**Issue follow-up (异常跟进)** shows each store's open and overdue issues across business dates. The default deadline is 24 hours after an issue is created and carries through handovers and reassignments.

The **inbox (消息)** sends handover, review, rework, and overdue reminders to the relevant staff or managers with links to the original issue.

Self-hosted deployments can enable overdue escalation and outbound notifications. When an issue remains open past its deadline and the escalation delay, store managers receive an inbox message. Headquarters can subscribe to escalations through a generic webhook, WeCom, an existing DingTalk group bot, or Feishu. [Configuration](./docs/DEVELOPMENT.md#配置外部通知与超时升级)

Staff and managers can report a leaking fridge or other unplanned issue directly from the workspace. Staff take ownership under their shift. Managers can assign the issue to an employee at their store. Evidence, handovers, and each fix stay on the same issue.

**Weekly store report (门店周报)** groups on-time, late, and missed checks by their original business date and lists recurring inspection findings. Checks skipped because of the schedule or an exemption are excluded from the completion-rate denominator. The report counts ad hoc reports and their open issues separately. Headquarters can filter by store, and managers can review daily results.

Headquarters and store managers can download the selected weekly report as CSV or Excel and search historical issues in the **Issue archive (异常档案)**. Corrective-action reports for one issue or a batch include the original evidence photo, photos from each corrective round, and the review timeline. Print the report or save it as a PDF from the browser. [Archive and export design](./docs/plans/08-issue-archive-and-exports.md)

## Developer docs

The frontend uses Vue 3, TypeScript, and Vite. The Java 21 backend uses Spring Boot and MyBatis-Plus. PostgreSQL stores operational records, and MinIO stores photos.

[Architecture and business rules](./docs/DEVELOPMENT.md) · [API contract](./docs/API.md) · [Backend guide](./backend/README.md) · [Frontend guide](./frontend/README.md)

## Contributing

Contributions to the code, tests, and documentation are welcome.

- Review the setup, extension points, and verification steps before submitting. [Contributing guide](./CONTRIBUTING.md#english)
- Use the templates to report a bug or suggest a feature. [Open an issue](https://github.com/wuning159/chain-store-ops/issues/new/choose)
- Describe what changed and how you verified it when submitting a fix, test, or documentation update. [Pull requests](https://github.com/wuning159/chain-store-ops/pulls)
