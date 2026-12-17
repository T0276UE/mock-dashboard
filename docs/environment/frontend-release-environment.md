# Frontend release environment proposal

## Recommended file layout

Do not continue using one shared root `.env` for browser build flags, Spring
credentials, Databricks credentials, and smoke-test credentials.

| File or secret group | Purpose | Commit? |
| --- | --- | --- |
| `.env.example` | Names, safe defaults, and documentation | Yes |
| `.env.local` | Local Vite build flags only | No |
| `backend/.env` | Local Spring and database secrets | No |
| deployment frontend variables | Production `VITE_*` build settings | Secret store/build settings |
| deployment backend secrets | Spring, Neon, and Databricks runtime credentials | Secret manager |
| CI smoke-test secret group | Neon service and test-only credentials | CI protected secrets |

Vite replaces `VITE_*` values in the browser bundle. They are public
configuration, never secrets.

## Minimal application variables

Frontend builds need only:

```dotenv
VITE_BACKEND_API_BASE_URL=https://api.example.internal
VITE_USE_BACKEND_SESSION=true
VITE_USE_BACKEND_CUSTOMER_ACCESS_FLOW=true
VITE_USE_BACKEND_DASHBOARD=false
```

The backend needs only these values for the current Postgres application path:

```dotenv
SPRING_DATASOURCE_URL=jdbc:postgresql://<direct-host>/neondb?sslmode=require&channelBinding=require
SPRING_DATASOURCE_USERNAME=<role>
SPRING_DATASOURCE_PASSWORD=<secret>
```

Keep `DATABASE_URL` only while Node-based Neon smoke tooling is used. Keep the
Databricks and Neon service groups only in environments that execute those
integrations. The current `VITE_DATABRICKS_SERVER_URL`,
`VITE_DATABRICKS_HTTP_PATH`, and `VITE_DATABRICKS_JDBC_URL` names should be
removed: Databricks connectivity belongs on the server or in CLI tooling, not
in the browser namespace.

## Credentials to rotate before an internal release

Regenerate and reverify:

1. Neon database password and both pooled/unpooled connection strings.
2. Databricks personal access token; prefer a service principal with minimum
   workspace and SQL warehouse permissions.
3. Neon Realtime secret.
4. Object-storage access key and secret; scope them to the required bucket.
5. Any credential that has appeared in a local shell history, screenshot,
   shared `.env`, issue, or chat transcript.
6. Future OAuth client secret, session-signing secret, and redirect URI list
   immediately before OAuth is enabled.

After rotation, verify Spring startup, Flyway validation, `/api/v1/security/csrf`,
the authenticated session endpoint, Databricks connectivity, and each enabled
Neon smoke check. Revoke the previous credential only after the new credential
has passed its check.

## Release blockers observed during this test pass

- The Spring `production` profile currently reaches the default `denyAll`
  security branch. A production authentication/security filter chain must be
  implemented before internal users can call application APIs.
- The browser session currently receives flat permission codes plus a combined
  customer list, not customer IDs scoped per permission. Spring remains the
  authority, but the frontend cannot perfectly predict cases such as upload
  access to only a subset of readable customers until the session contract
  returns scoped effective grants.
- `npm audit` currently reports critical and high advisories, including direct
  findings for Vite, Databricks SQL, Neon CLI, and WebSocket dependencies.
  Resolve or explicitly risk-accept these before producing a release artifact.
