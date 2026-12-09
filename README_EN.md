<h1 align="center">
  <img src="./docs/images/xunban-banner.png" alt="Xunban" width="100%">
</h1>

<p align="center"><strong>Store operations for chains</strong><br>Closing checks, shift handovers, and manager review</p>

<p align="center">
  <a href="./backend/README.md"><img src="https://img.shields.io/badge/Java-21-b65b30?style=flat" alt="Java 21"></a>
  <a href="./backend/pom.xml"><img src="https://img.shields.io/badge/Spring%20Boot-4.2-527b35?style=flat" alt="Spring Boot 4.2"></a>
  <a href="./frontend/README.md"><img src="https://img.shields.io/badge/Vue-3-28785c?style=flat" alt="Vue 3"></a>
  <a href="./docs/DEVELOPMENT.md"><img src="https://img.shields.io/badge/PostgreSQL-18-396682?style=flat" alt="PostgreSQL 18"></a>
</p>

<p align="center">
  <a href="./README.md">简体中文</a> ·
  <a href="#quick-start">Quick start</a> ·
  <a href="#workflow-example">Workflow example</a> ·
  <a href="#developer-docs">Developer docs</a> ·
  <a href="#contributing">Contributing</a>
</p>

## Overview

Xunban helps store teams complete daily checks and follow up on issues across shifts. Operations teams at headquarters can see which stores have submitted their checks, which issues still need attention, and who is responsible for each one.

The first version covers restaurant closing checks. You can run it locally from source with a sample store and accounts for all three roles. The app interface is in Chinese.

## Workspaces

| Workspace | What you can do |
| --- | --- |
| **Headquarters** | Filter by store and business date to see overdue checks, open issues, and fixes awaiting review. Open an issue to see its history. |
| **Store manager** | Compare the original and follow-up photos. Approve the fix to close the issue, or return it to the employee who submitted it with a reason. |
| **Store staff** | Complete the closing checklist, photograph a finding, and fix it during the shift or hand it over with notes for the next shift. |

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

## Developer docs

The frontend uses Vue 3, TypeScript, and Vite. The Java 21 backend uses Spring Boot and MyBatis-Plus. PostgreSQL stores operational records, and MinIO stores photos.

[Architecture and business rules](./docs/DEVELOPMENT.md) · [API contract](./docs/API.md) · [Backend guide](./backend/README.md) · [Frontend guide](./frontend/README.md)

## Contributing

Contributions to the code, tests, and documentation are welcome.

- To report a setup or API integration issue, include the steps to reproduce it, the expected result, and what happened. You can also suggest features here. [Open an issue](https://github.com/wuning159/chain-store-ops/issues)
- To contribute a fix, test, or documentation change, open a pull request and describe what you changed and how you verified it. [Pull requests](https://github.com/wuning159/chain-store-ops/pulls)
