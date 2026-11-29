# Milestone 3, Session 4: Notifications

## What is implemented

- In-app notification records are created inside the transaction that changes a booking, waitlist offer, maintenance work order, sharing request, agreement, or access grant. Unique per-user event keys prevent duplicate records.
- The signed-in user's notification center supports type/read filters, paging, unread counts, mark-read, and mark-all-read. A WebSocket sends unread count updates; the browser also polls every 60 seconds and pauses polling while the tab is hidden.
- Email, SMS, and push preferences are per account. Email defaults on; SMS and push default off. SMS requires a phone number in Profile. Browser push registration supports multiple devices.
- A database outbox dispatches channels asynchronously. Failed deliveries retry every five minutes, up to three attempts. Old notifications without outbox deliveries are picked up after two minutes.
- Scheduled reminders run in `app.platform-time-zone` (default `Asia/Kolkata`): booking reminders every five minutes for the 55–60 minute window, expired calibration reminders at 6:00 AM, and idle equipment reminders at 6:30 AM.

## Broker note

The project has no Kafka or RabbitMQ service configured. This implementation uses PostgreSQL's transactional outbox and a scheduled worker so notification events are durable and asynchronous without requiring a new broker service. If the deployment later adds Kafka or RabbitMQ, the outbox can publish to it while preserving the event transaction.

## Provider configuration

All provider settings are optional for local development. In-app notifications work without an external provider. Configure the following environment variables before starting the application to deliver external channels:

### Email (Spring `JavaMailSender`)

```powershell
$env:SMTP_HOST = "smtp.gmail.com"
$env:SMTP_PORT = "587"
$env:SMTP_USERNAME = "your-sender@gmail.com"
$env:SMTP_PASSWORD = "your-Google-app-password"
$env:SMTP_FROM = "your-sender@gmail.com"
```

Use an email provider's SMTP credentials or an app password. Do not use a personal Gmail account password.

### SMS (Twilio)

```powershell
$env:TWILIO_ACCOUNT_SID = "AC..."
$env:TWILIO_AUTH_TOKEN = "..."
$env:TWILIO_FROM = "+1..."
```

The recipient must have a valid phone number in their Profile, and SMS must be enabled in Notification preferences.

### Browser push (Firebase)

Set the Firebase web app configuration and VAPID key:

```powershell
$env:FIREBASE_API_KEY = "..."
$env:FIREBASE_AUTH_DOMAIN = "your-project.firebaseapp.com"
$env:FIREBASE_PROJECT_ID = "your-project"
$env:FIREBASE_MESSAGING_SENDER_ID = "..."
$env:FIREBASE_APP_ID = "..."
$env:FIREBASE_VAPID_KEY = "..."
$env:FIREBASE_SERVICE_ACCOUNT_BASE64 = "..."
```

The browser requests notification permission only when Push is enabled. `FIREBASE_SERVICE_ACCOUNT_BASE64` is the base64-encoded contents of a Firebase service account JSON file with Firebase Cloud Messaging access. Keep it secret; it is only read by the backend. Push delivery uses Firebase Cloud Messaging HTTP v1 with OAuth 2.0. The Firebase web app configuration and VAPID public key are client values; the service account is not returned to the browser.

## API

Authenticate first with `POST /api/auth/login` (the browser session cookie is required), then use:

- `GET /api/notifications?unread=true&type=BOOKING_REMINDER&page=0&size=20`
- `GET /api/notifications/unread-count`
- `PATCH /api/notifications/{id}/read`
- `POST /api/notifications/read-all`
- `GET` and `PUT /api/notifications/preferences`
- `POST` and `DELETE /api/notifications/devices`
- `GET /api/notifications/push-config`
- `GET` and `PUT /api/auth/profile` for the SMS phone number

Notification ownership is enforced on the server. A user cannot read or change another user's notifications or device tokens.

## Local API walkthrough

1. Start PostgreSQL and the application as described in the project README.
2. Sign in at `http://localhost:8080/workspace.html`.
3. Open **Notification Center**, **Notification preferences**, or **Profile** from the workspace menu.
4. Import `postman/Milestone-3-Session-4.postman_collection.json` in Postman. Use the same origin and sign-in first so Postman's cookie jar retains the session.

The Maven package was compiled with tests skipped. API/PostgreSQL runtime behavior still needs a local database session to verify.
