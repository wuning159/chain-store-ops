# Xunban · Store operations for chains

Xunban helps store teams complete daily checks and follow up on issues across shifts. Operations teams at headquarters can see which stores have submitted their checks, which issues still need attention, and who is responsible for each one.

The first version covers restaurant closing checks. You can run it locally from source with a sample store and accounts for all three roles. The app interface is in Chinese.

[简体中文](./README.md) · [Quick start](#quick-start) · [Workflow example](#workflow-example) · [Developer docs](#developer-docs) · [Contributing](#contributing)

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

<details>
<summary>View the same issue on the headquarters dashboard</summary>

![Headquarters dashboard showing the submitted closing check and the closed issue](./docs/images/hq-workspace.png)

</details>

## Developer docs

The frontend uses Vue 3, TypeScript, and Vite. The Java 21 backend uses Spring Boot and MyBatis-Plus. PostgreSQL stores operational records, and MinIO stores photos.

[Architecture and business rules](./docs/DEVELOPMENT.md) · [API contract](./docs/API.md) · [Backend guide](./backend/README.md) · [Frontend guide](./frontend/README.md)

## Contributing

If you work in store operations, share an anonymized example from your store. Tell us who was involved, how you expected the work to move between them, and where it got stuck. For a bug report, include the steps to reproduce it, what you expected, and what happened. [Open an issue](https://github.com/wuning159/chain-store-ops/issues)

Fixes, documentation improvements, and tests are welcome. In your pull request, describe the change and how you checked it. [Pull requests](https://github.com/wuning159/chain-store-ops/pulls)
