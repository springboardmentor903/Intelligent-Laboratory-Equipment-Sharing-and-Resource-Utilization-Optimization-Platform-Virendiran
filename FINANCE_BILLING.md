# Milestone 3 Session 3: Usage Costs and Billing

## Included

- Booking checkout writes one charge in the same PostgreSQL transaction as closing the usage log and completing the booking. Charges use actual whole minutes, snapshot the agreement rate for shared bookings or equipment hourly cost for local bookings, and skip zero-minute usage.
- Cost APIs provide personal and institution charges, equipment usage cost with maintenance cost kept separate, department allocation and unallocated amounts, and budget consumption/status.
- Invoice generation groups eligible pending charges by partner institution or department and locks the source rows to prevent duplicate invoicing. Draft invoice numbers use `INV-year-six digits`; canceling a draft or issued invoice releases its charges back to pending.
- Invoices support detail with charge rows, issue, paid and cancel actions. The API derives overdue status from the due date.
- A single workspace page at `/workspace.html#/finance.html` provides usage charges, cost overview charts/tables, budgets, invoices, and financial summary. It is role filtered by the workspace and rechecked by the APIs.

## Configuration

Optional settings in `application.properties` (or matching environment variables):

- `FINANCE_FISCAL_START_MONTH=1` (January through December, 1–12)
- `FINANCE_DEFAULT_TAX_RATE=0` (percentage used when invoice request omits `taxRate`)
- `FINANCE_INVOICE_DUE_DAYS=30`

Budgets are keyed by department and fiscal year. The selected fiscal year is named for the calendar year in which the configured fiscal start month occurs.

## API outline

- `GET /api/finance/charges/my`
- `GET /api/finance/charges/institution`
- `GET /api/finance/charges/department`
- `GET /api/finance/costs/equipment`
- `GET /api/finance/costs/departments`
- `GET /api/finance/budgets?fiscalYear=2026`, `PUT /api/finance/budgets`
- `GET /api/finance/invoices`, `GET /api/finance/invoices/{id}`
- `POST /api/finance/invoices/generate`
- `POST /api/finance/invoices/{id}/ISSUE|PAID|CANCEL`
- `GET /api/finance/summary`

Import `postman/Milestone-3-Session-3.postman_collection.json` into Postman. Set the sample credentials and IDs to existing test accounts/data. Postman must retain its session cookie; use a researcher/student login for personal charges and an Institution Administrator login for institution costs, budgets, and invoice generation.

## Start locally

Start PostgreSQL first, then start the Spring Boot app from the project directory with `.\mvnw.cmd spring-boot:run` (PowerShell). Open `http://localhost:8080/workspace.html` and select **Usage costs and invoices** after signing in.
