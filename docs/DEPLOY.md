# Deploying the demo (free tiers)

| Piece | Service | Config in the repo |
|---|---|---|
| PostgreSQL | Neon (free) | — |
| Redis | Render Key Value (free 25 MB) | `render.yaml` |
| API | Render web service, Docker, free plan | `render.yaml`, `backend/Dockerfile` |
| Web | Vercel, Vite preset | `frontend/vercel.json` |
| Events | no broker: `EVENTS_MODE=inline` | `InlineTransport` |
| Keep-alive | GitHub Actions cron | `.github/workflows/keep-alive.yml` |

The web app calls `/api/...` on its own domain. Vercel forwards those requests to Render, so the browser sees
one origin: no CORS, and the refresh cookie (`HttpOnly`, `SameSite=Lax`, `Secure`) stays first-party.

## 1. Database: Neon

1. Create a project (region close to the API, e.g. AWS Singapore) and a database `stockpilot`.
2. Copy the **direct** connection string (Connect → connection pooling off), not the `-pooler` one. Flyway and
   server-side prepared statements want a real session. Use it as is for `DATABASE_URL`: the API converts
   `postgresql://user:password@host/db?sslmode=require` to JDBC (`DatabaseUrlEnvironmentPostProcessor`).

Flyway creates the schema on the API's first start.

## 2. Redis: Render Key Value

Nothing to do: `render.yaml` creates `stockpilot-cache` and wires its internal URL into `REDIS_URL`.
It's only reachable inside Render, so the seeder (step 5) runs without the cache (`REPORT_CACHE_ENABLED=false`).

## 3. API: Render

1. Dashboard → **New → Blueprint** → pick this repository. Render reads `render.yaml`.
2. Fill in the variables marked `sync: false`: `DATABASE_URL`, `APP_WEB_URL`
   (the Vercel URL from step 4; set it afterwards if you don't know it yet), and SMTP if you want real emails.
   `JWT_SECRET` is generated.
3. Deploy. The first build takes a few minutes. Check `https://<service>.onrender.com/actuator/health`.

If the service name isn't `stockpilot-api`, change the URL in `frontend/vercel.json` to match.

## 4. Web: Vercel

1. **Add New → Project** → this repository, **Root Directory `frontend`**. `vercel.json` sets the build.
2. Deploy, then put the resulting URL into Render's `APP_WEB_URL`.

## 5. Demo data

Run the seeder once from your machine against Neon. It goes through the real services, so it takes a while
over the internet. Fewer products and days keep it short:

```bash
cd backend && ./mvnw -q package -DskipTests
EVENTS_MODE=inline REPORT_CACHE_ENABLED=false \
  DATABASE_URL='postgresql://…@…neon.tech/stockpilot?sslmode=require' \
  java -jar target/backend-*.jar --spring.profiles.active=seed --app.seed.reset=true \
  --app.seed.products=300 --app.seed.sales-days=30
```

The seeder leaves its events in the outbox. The running API picks them up and raises the initial alerts.

## 6. Keep-alive

Render's free plan sleeps after 15 idle minutes, and a cold start takes about 4 minutes. In GitHub → Settings →
Variables → Actions, add `API_HEALTH_URL` = `https://<service>.onrender.com/actuator/health`. The workflow
is scheduled every 10 minutes and waits up to 10 minutes for a healthy answer, so a failed run means the API
really is down. 750 free instance hours a month cover one service running all month.

GitHub often delays or drops scheduled runs (we've seen gaps of 5 to 8 hours), so the workflow alone doesn't keep
the demo awake. For that, point an external uptime monitor (e.g. UptimeRobot or cron-job.org) at the same URL,
every 5 to 10 minutes.

## Notes and limits

- **Memory:** the image is checked with a 512 MB limit (about 410 MB resident after reports and stock lists).
  `JAVA_TOOL_OPTIONS` caps the heap at 60% to leave room for metaspace and threads.
- **Client IP:** login rate limits are per IP. Render trusts `X-Forwarded-For` from any proxy
  (`SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES=.*`), because Vercel's egress addresses aren't a fixed list. Vercel
  overwrites that header with the real client IP. Someone calling the Render URL directly could fake it, but
  the per-account limit still applies.
- **Metrics:** `/actuator/prometheus` isn't exposed in production (`MANAGEMENT_ENDPOINTS=health,info`).
- **Kafka instead of inline:** set `EVENTS_MODE=kafka` and `KAFKA_BOOTSTRAP_SERVERS` (plus SASL/SSL settings,
  e.g. `SPRING_KAFKA_PROPERTIES_*`) for a hosted broker such as Aiven.
- **Shared demo logins:** anyone can sign in as the demo owner and change things. Re-run the seeder with
  `--app.seed.reset=true` to restore the demo data.
