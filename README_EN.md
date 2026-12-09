# Xunban · 巡班

Closing checks, shift handovers, and manager review for restaurant chains.

[简体中文](./README.md) · [Quick start](#quick-start) · [Developer docs](#developer-docs)

At the North Street restaurant, the closing crew spots a curled mat, puts out a warning sign, and hands the issue over to the morning shift. The store manager can see who took over, what they did, and how the repair compares with the original photo.

<p align="center">
  <img src="./docs/images/shift-handover.png" width="320" alt="The morning employee sees the handover notes and can accept the issue">
  <img src="./docs/images/manager-review.png" width="320" alt="The store manager compares discovery and repair photos, then returns the issue or closes it">
</p>

*Handover and manager review screens with sample data and photos. The app interface is in Chinese.*

## One issue across two shifts

- **Store staff** photograph the problem during the closing check. They can fix it on the spot or leave notes on what they did and what remains. The outgoing employee stays responsible until the incoming employee accepts the handover.
- **The store manager** compares the photos and closes the issue or returns it to the employee who submitted the fix. That employee can submit another attempt on the same issue, with earlier photos and feedback still available.
- **Headquarters** tracks check submissions and open issues separately. The full record stays under the store’s original business date, even if the issue takes until the next day to close.

<details>
<summary>See the headquarters dashboard</summary>

![Headquarters dashboard showing the submitted closing check and the closed issue as separate records](./docs/images/hq-workspace.png)

</details>

## Quick start

You’ll need Java 21, Node.js 24, PostgreSQL 18, and a private MinIO bucket. The demo comes with a restaurant, closing checklist, shifts, and accounts.

```sh
git clone https://github.com/wuning159/chain-store-ops.git
cd chain-store-ops
```

Start the backend with the `demo` profile and a dedicated database. The guide has PowerShell and Bash commands. [Backend setup (中文)](./backend/README.md#本机启动)

From the repository root in a second terminal, start the frontend.

```sh
cd frontend
npm ci
npm run dev
```

Open [localhost:5173](http://localhost:5173). Try `night` to submit a check, `morning` to accept a handover, `manager` to review it, and `hq` to trace the issue. All four accounts use the `CHAINSTORE_DEMO_PASSWORD` you configured.

## Developer docs

The app pairs a Vue 3 and TypeScript frontend with a Java 21 backend using Spring Boot and MyBatis-Plus. PostgreSQL stores operational records, and MinIO stores photos.

[Architecture and business rules](./docs/DEVELOPMENT.md) · [API contract](./docs/API.md) · [Backend guide](./backend/README.md) · [Frontend guide](./frontend/README.md)
