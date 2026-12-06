# Lab Resource Platform

**A role-based platform for laboratory equipment booking, utilization, maintenance, and inter-institution sharing.**

The application combines a Java/Spring Boot API with a browser-based workspace served by the same application. PostgreSQL stores platform data, and role-scoped access controls determine which dashboards and actions each account can use.

**Live demo:** [Open the Lab Resource Platform](https://lab-resource-platform-api.onrender.com/workspace.html). The free Render service may take a short time to wake after inactivity.

![Java 21](https://img.shields.io/badge/Java-21-blue)
![Spring Boot 4](https://img.shields.io/badge/Spring%20Boot-4-green)
![PostgreSQL](https://img.shields.io/badge/Database-PostgreSQL-4169E1)

## Contents

- [Platform features](#platform-features)
- [Role access](#role-access)
- [Technology](#technology)
- [Run locally on Windows](#run-locally-on-windows)
- [Demo accounts](#demo-accounts)
- [Configuration](#configuration)
- [API and Postman](#api-and-postman)
- [Deployment](#deployment)
- [Project layout](#project-layout)
- [Security notes](#security-notes)

## Platform features

- **Equipment catalog:** browse and manage laboratory instruments, departments, status, documents, and equipment details.
- **Bookings:** availability calendar, approval workflow, booking history, check-in/check-out, recurring bookings, conflict suggestions, and waitlists.
- **Live monitoring:** current equipment status and utilization events, with manager-only details where appropriate.
- **Utilization analytics:** department and institution summaries, trends, heatmaps, demand, idle equipment, and alerts.
- **Inter-institution sharing:** shared equipment listings, access requests, reviews, agreements, shared schedules, fees, partner analytics, and reports.
- **Maintenance and calibration:** maintenance requests and work orders, technician tasks, calibration status and reminders, certificates, equipment documents, and reports.
- **Finance:** usage charges, budgets, cost allocation, and invoices.
- **Notifications:** in-app notifications, read status, preferences, and optional email, SMS, and browser push integrations.
- **Dashboards and exports:** role-specific dashboards and PDF/Excel report downloads.
- **Role Access Center:** one landing page groups each administrator, Department Head, Lab Manager, and Lab Technician's milestone tools and opens them in the shared workspace.

## Role access

| Role | Main workspace capabilities |
| --- | --- |
| System Administrator | Platform-wide administration, institution selection, users, equipment, and analytics |
| Institution Administrator | Institution-scoped access across the milestones, including user and department administration, approvals, equipment, maintenance and calibration, finance, sharing decisions, analytics, and reports |
| Lab Manager | Booking approvals, utilization, maintenance, calibration, and technician workload |
| Department Head | Department-scoped dashboard and analytics, bookings, waitlist, maintenance requests, and read-only department sharing requests |
| Lab Technician | Assigned maintenance and calibration tasks, including task status and completion actions |
| Researcher / Student | Equipment catalog, bookings, waitlist, maintenance requests, shared equipment, and personal costs |

The workspace is available at `/workspace.html`. Institution Administrators, Department Heads, Lab Managers, Lab Technicians, and System Administrators land on a role-specific Access Center. Sign in with an account assigned to the desired role; APIs also enforce role and institution/department scope.

## Technology

- Java 21
- Spring Boot 4.1
- Maven Wrapper (`mvnw.cmd` on Windows)
- PostgreSQL 17
- HTML, CSS, and JavaScript served by Spring Boot
- WebSockets for live status and notification updates
- Docker Compose for local PostgreSQL
- Render Blueprint and Docker deployment configuration

## Architecture

```mermaid
flowchart LR
    U[User browser] -->|Workspace pages and session API| A[Spring Boot application]
    U <-->|Live status and notification updates| W[WebSocket endpoints]
    W --- A
    A --> P[(PostgreSQL)]
    A --> F[Private local or S3-compatible file storage]
    A --> N[Optional email, SMS, and push providers]
```

## Run locally on Windows

### Prerequisites

- Java 21 or newer
- Docker Desktop with its Linux engine running
- PowerShell

### Start PostgreSQL

From the repository root:

```powershell
docker compose up -d
docker compose ps
```

Wait until `lab-resource-postgres` reports healthy.

### Configure and start the app

Set the local database connection and an administrator login in the same PowerShell window:

```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/labresource"
$env:DB_USER = "labresource"
$env:DB_PASSWORD = "labresource-local-dev"
$env:ADMIN_EMAIL = "your-admin@example.com"
$env:ADMIN_PASSWORD = "replace-with-a-long-unique-password"
```

Start Spring Boot:

```powershell
.\mvnw.cmd spring-boot:run
```

The Maven wrapper downloads Maven for the project if needed; a global Maven installation is not required. The application initializes its PostgreSQL schema on startup.

Open the single-site workspace:

```text
http://localhost:8080/workspace.html
```

The project also includes direct pages for troubleshooting and development, but the workspace is the normal entry point.

### Optional: load sample data

Sample data is disabled by default for a local run. To load demo records, set these variables before starting the app:

```powershell
$env:DEMO_DATA_ENABLED = "true"
$env:DEMO_DATA_PASSWORD = "choose-a-private-password-of-12-chars-or-more"
.\mvnw.cmd spring-boot:run
```

Wait for `DEMO_DATA_READY` in the application log. The seeder runs once per database and does not overwrite existing data. Sample role emails are listed in [DEMO_DATA.md](DEMO_DATA.md). All demo accounts use the configured `DEMO_DATA_PASSWORD`; the password is not printed by the app.

### Stop the app and database

Stop Spring Boot with `Ctrl+C`. Stop PostgreSQL while preserving its data with:

```powershell
docker compose down
```

## Demo accounts

When demo data is enabled, the seeded accounts include:

| Role | Email |
| --- | --- |
| Institution Administrator | `demo.admin@labresource.local` |
| Lab Manager | `demo.manager@labresource.local` |
| Department Head | `demo.head@labresource.local` |
| Lab Technician | `demo.technician@labresource.local` |
| Researcher / Student | `demo.researcher@labresource.local` |
| Partner Researcher | `demo.partner@labresource.local` |

Use the `DEMO_DATA_PASSWORD` configured for that database. The System Administrator uses `ADMIN_EMAIL` and `ADMIN_PASSWORD`, not the demo-account password. See [DEMO_DATA.md](DEMO_DATA.md) for the demo dataset and Render account notes.

## Configuration

Configuration can be provided through environment variables. Local defaults are defined in `src/main/resources/application.properties`.

| Variable | Purpose | Default / note |
| --- | --- | --- |
| `DB_URL` | PostgreSQL JDBC URL | `jdbc:postgresql://localhost:5432/labresource` |
| `DB_USER` | Database user | `postgres` in application properties; Compose uses `labresource` |
| `DB_PASSWORD` | Database password | Set for your local database |
| `ADMIN_EMAIL` | System Administrator sign-in email | Required to enable admin login |
| `ADMIN_PASSWORD` | System Administrator password | Required; keep secret and use a unique value |
| `COOKIE_SECURE` | Require HTTPS for session cookie | `false` locally; set `true` for HTTPS deployment |
| `DEMO_DATA_ENABLED` | Enable one-time sample data seeding | `false` in application properties |
| `DEMO_DATA_PASSWORD` | Shared password for seeded users | At least 12 characters when seeding |
| `PLATFORM_TIME_ZONE` | Time zone for schedules and reminders | `Asia/Kolkata` |
| `FILE_STORAGE_PROVIDER` | Private upload provider (`local` or `s3`) | `local` |
| `FILE_STORAGE_LOCAL_DIRECTORY` | Local private upload directory | `./uploads/private` |
| `FILE_STORAGE_LOCAL_SIGNING_SECRET` | Secret used to sign local file links | Set a private secret in production |
| `S3_BUCKET`, `AWS_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` | S3-compatible object storage | Required only with `FILE_STORAGE_PROVIDER=s3` |

Optional notification integrations (SMTP, Twilio, Firebase) are documented in [NOTIFICATIONS.md](NOTIFICATIONS.md). S3-compatible storage and private file handling are documented in [CALIBRATION_FILE_STORAGE.md](CALIBRATION_FILE_STORAGE.md). Billing configuration is documented in [FINANCE_BILLING.md](FINANCE_BILLING.md).

## API and Postman

The API is served from the same origin as the frontend under `/api`. Authentication uses an HTTP session cookie. Sign in before calling protected endpoints, and keep the cookie jar enabled in Postman.

Common endpoint groups include:

| Area | Example routes |
| --- | --- |
| Authentication | `POST /api/auth/login`, `POST /api/auth/register`, `GET /api/auth/me` |
| Bookings | `/api/bookings`, `/api/bookings/recurring`, `/api/waitlist` |
| Equipment and monitoring | `/api/instruments`, `/api/equipment/status`, `/api/maintenance/equipment/status` |
| Utilization analytics | `/api/analytics/utilization/summary`, `/api/analytics/utilization/heatmap`, `/api/analytics/utilization/demand` |
| Sharing | `/api/sharing/listings`, `/api/sharing/requests`, `/api/sharing/agreements`, `/api/sharing/analytics` |
| Maintenance | `/api/maintenance/requests`, `/api/maintenance/work-orders`, `/api/maintenance/calibrations`, `/api/maintenance/tasks/my` |
| Notifications | `/api/notifications`, `/api/notifications/preferences`, `/api/notifications/devices` |
| Finance | `/api/finance/charges`, `/api/finance/budgets`, `/api/finance/invoices` |
| Dashboards | `/api/dashboard/researcher`, `/api/dashboard/manager` (Lab Manager / department-scoped Department Head), `/api/dashboard/technician`, `/api/dashboard/institution` |

Import the collections under [`postman/`](postman/) to explore the milestone API flows. Use local or demo credentials and IDs from your own database. Keep Postman's session cookies enabled between requests.

## Deployment

The repository includes a [`Dockerfile`](Dockerfile) and [`render.yaml`](render.yaml) for deploying the Spring Boot application and PostgreSQL database on Render. The frontend and API remain on the same origin, so session authentication and WebSockets work without a separate frontend host.

See [DEPLOYMENT.md](DEPLOYMENT.md) for the Render setup and operational notes. The configured local file storage directory on a free Render web service is ephemeral; uploaded files may be lost when the service restarts or redeploys. Use it for demonstrations only, or configure private S3-compatible storage for persistent objects.

## Project layout

```text
src/main/java/com/labresource/platform/auth/  Spring Boot APIs and domain services
src/main/resources/static/                    Workspace pages, styles, and browser scripts
src/main/resources/application.properties      Application configuration defaults
postman/                                      Postman collections for milestone API flows
compose.yaml                                  Local PostgreSQL service
Dockerfile                                    Container build and runtime
render.yaml                                   Render web service and database Blueprint
DEMO_DATA.md                                  Sample accounts and data setup
DEPLOYMENT.md                                 Render deployment guidance
```

## Security notes

- Never commit passwords, API keys, database URLs containing credentials, service-account files, or uploaded documents.
- Use unique secrets for the System Administrator, database, demo users, and file-link signing key.
- Keep S3 buckets private and grant only the object permissions the application needs.
- Uploaded certificates and documents are private. The backend validates file size and content and provides short-lived authorized view links.
- Demo data and demo credentials are for presentations and development; disable demo seeding for a production deployment.
- Local Compose credentials are for local development only. Do not expose the database port to an untrusted network.

## License

No open-source license is currently specified. Unless the repository owner adds a license, all rights remain with the repository owner.
