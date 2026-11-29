# Local demonstration data

The demo seeder is opt-in. It adds sample records once to PostgreSQL when `DEMO_DATA_ENABLED=true`; it does not clear existing data. Do not enable it for a production database.

In PowerShell, from the project folder:

```powershell
docker compose up -d
$env:DB_URL = "jdbc:postgresql://localhost:5432/labresource"
$env:DB_USER = "labresource"
$env:DB_PASSWORD = "labresource-local-dev"
$env:DEMO_DATA_ENABLED = "true"
.\mvnw.cmd -s target/maven-local-settings.xml spring-boot:run
```

Wait for `DEMO_DATA_READY` in the terminal, then visit <http://localhost:8080/workspace.html>. The seeder records a `milestone-demo-v1` marker, so restarting the app will not duplicate the dataset. Set `$env:DEMO_DATA_ENABLED = "false"` (or open a fresh PowerShell window) after the first seed.

## Demo sign-ins

The sample database accounts use this password:

```text
DemoAccess123!
```

| Role | Email |
| --- | --- |
| Institution Administrator | `demo.admin@labresource.local` |
| Lab Manager | `demo.manager@labresource.local` |
| Department Head | `demo.head@labresource.local` |
| Lab Technician | `demo.technician@labresource.local` |
| Researcher / Student | `demo.researcher@labresource.local` |
| Partner Researcher | `demo.partner@labresource.local` |

The system administrator still signs in with the `ADMIN_EMAIL` and `ADMIN_PASSWORD` configured in the app's environment. A pending Department Head account is also seeded for the approvals screen: `demo.pending.head@labresource.local` (it cannot sign in until approved).

The sample records cover the equipment catalog, approvals, bookings and history, a held slot and recurring series, live usage, waitlist, sharing requests and agreement access, calibration, maintenance, notifications, utilization snapshots, lifecycle and procurement metrics, charges, budgets, and invoices.
