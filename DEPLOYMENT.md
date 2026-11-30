# Public demo deployment (Render)

This app is a Java 21 Spring Boot project whose static HTML/CSS/JavaScript files live inside the Spring application. Deploy the entire app to Render, together with PostgreSQL. The frontend and API then share one origin, so session cookies, API calls, and WebSockets work without a separate frontend host or CORS proxy.

## 1. Deploy the backend and database on Render

1. Sign in to Render with the GitHub account that can access this repository.
2. Choose **New > Blueprint**, connect the repository, and let Render read `render.yaml` from the repository root.
3. Use the free service and database options in the Blueprint. When prompted, enter `ADMIN_EMAIL` (your admin email) and a strong, unique `ADMIN_PASSWORD`. Keep this password private.
4. Apply the Blueprint and wait for the `lab-resource-platform-api` service to become **Live**. Open its `https://...onrender.com` URL and confirm that the sign-in page loads.

The Dockerfile builds the runnable Spring Boot JAR with Maven and Java 21. Render's `PORT` is passed to Spring Boot. The application accepts Render's PostgreSQL connection URI and strips credentials from the JDBC URL before logging it; `DB_USER` and `DB_PASSWORD` are injected separately.

## 2. Demo data and checks

`DEMO_DATA_ENABLED` is false by default. To create sample accounts and sample records for a presentation, temporarily set it to `true` in the Render backend environment, deploy/restart once, and wait for `DEMO_DATA_READY` in the service logs. Demo accounts use the shared password documented in `DEMO_DATA.md`; reset or avoid those accounts before sharing the public site. Set the variable back to `false` afterward.

Check Render logs for `DATABASE_CONNECTED` and a successful Spring Boot startup. Open the Render service URL and test sign-in, API-backed page navigation, report export, live monitoring, notifications, and a small PDF upload followed by View.

## 3. Free-tier limitations

This configuration selects Render's free web service and free PostgreSQL database. Free web services can sleep when idle, so the first request may take around a minute to wake. Render's free PostgreSQL database expires after 30 days. The free web service has an ephemeral filesystem: files under `/tmp/lab-resource-uploads` can disappear after a restart, sleep, or redeploy. This is suitable for a short demonstration, but don't upload confidential records or rely on it for permanent files. Keeping local uploads across restarts requires a persistent disk, which Render only provides on a paid service; no paid storage is configured here.
