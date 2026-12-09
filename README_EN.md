<h1 align="center">Xunban · 巡班</h1>

<p align="center">Store operations for chains, starting with restaurant closing checks.</p>

<p align="center">
  <a href="./README.md">简体中文</a> · <strong>English</strong><br>
  <a href="#how-it-works">How it works</a> · <a href="#quick-start">Quick start</a> · <a href="#developer-docs">Developer docs</a>
</p>

The closing shift can fix an issue on the spot or hand it over for the next shift to accept. Store managers review the photos, and headquarters can see which checks were submitted and which issues are still open under the original business date.

![Headquarters dashboard showing a submitted closing check and a closed issue at the North Street location](./docs/images/hq-workspace.png)

*Headquarters dashboard with North Street demo data. The current interface is in Chinese.*

## How it works

During closing checks at the North Street location (北街店), the night shift finds a loose mat by the back door. An employee photographs it and submits the check, creating issue `YC-0042`.

1. **The night shift can fix it or hand it over.** The employee can fix the mat and submit a photo during the same shift. If the fix needs to wait, the employee leaves a note on what they did and what remains. The issue stays assigned to them until someone on the morning shift accepts it.
2. **The morning shift takes over the same issue.** The employee accepts the handover, fixes the mat, and submits a fresh photo for review.
3. **The store manager compares the photos and reviews the fix.** If the manager sends it back, the employee who submitted the fix adds a new round of evidence to the original issue. Previous photos and review notes stay on record. The manager closes the issue once the fix passes review.
4. **Headquarters tracks both the check and the issue.** The dashboard shows which stores submitted their checks and which issues are still open. Headquarters can open the original check and trace the handover, photos, and sign-off under the store’s original business date, even when the work runs into the next day.

## Quick start

To run the demo from source, you’ll need **Java 21**, **Node.js 24**, **PostgreSQL 18**, and **MinIO** with a private bucket. The demo includes a preconfigured store, shifts, a closing checklist, and accounts for all three roles.

```sh
git clone https://github.com/wuning159/chain-store-ops.git
cd chain-store-ops
```

1. Prepare a dedicated demo database and private bucket, then follow the PowerShell or Bash setup steps to configure and start the backend. The API listens on local port `8080` by default. [Backend setup (中文)](./backend/README.md#本机启动)
2. Open a second terminal in the repository and start the web app.

   ```sh
   cd frontend
   npm ci
   npm run dev
   ```

3. Open the address printed by Vite, usually `http://localhost:5173`. Sign in as `night` for the closing check, `morning` for the handover, `manager` for review, and `hq` to inspect the results. On a fresh demo database, all four accounts use the `CHAINSTORE_DEMO_PASSWORD` you set locally.

## Developer docs

The frontend and backend run and build separately from a single repository. The backend uses Java 21, Spring Boot, Spring Security, MyBatis-Plus, and Flyway. The frontend uses Vue 3, TypeScript, and Vite. PostgreSQL stores operational records, and a private MinIO bucket holds the photos.

| Guide | What it covers |
| --- | --- |
| [Development guide (中文)](./docs/DEVELOPMENT.md) | Architecture, business rules, and acceptance scenarios |
| [API contract (中文)](./docs/API.md) | Sessions, dashboards, checks, attachments, and issue actions |
| [Backend guide (中文)](./backend/README.md) | Configuration, startup, and PostgreSQL tests |
| [Frontend guide (中文)](./frontend/README.md) | Local development, production build, and Chrome tests |

The initial verification passed 11 backend tests against PostgreSQL 18.7 and two Chrome tests with controlled API responses. A separate end-to-end run used PostgreSQL and MinIO and verified that an uploaded photo was readable after restarting MinIO.
