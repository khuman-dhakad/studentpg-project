# STUDENTPG — RENDER PRODUCTION DEPLOYMENT GUIDE

This document provides the deployment reference and required environment variables for hosting the Spring Boot backend on [Render](https://render.com) behind the same-origin Next.js proxy on Vercel (`Option B`: `Browser -> Next.js /api/* -> Render backend`).

---

## 1. Render Service Configuration

| Setting | Value / Recommendation |
| :--- | :--- |
| **Service Type** | Web Service |
| **Runtime / Environment** | `Docker` (or `Java`) |
| **Root Directory** | `backend` |
| **Branch** | `main` (or active release branch) |
| **Build Command** (if native Java) | `./mvnw clean package -DskipTests` |
| **Start Command** (if native Java) | `java -Dserver.port=$PORT $JAVA_OPTS -jar target/backend-0.0.1-SNAPSHOT.jar` |
| **Health Check Path** | `/actuator/health` |
| **Auto-Deploy** | `Yes` |

---

## 2. Environment Variables Specification

> [!CAUTION]
> Never hardcode secrets in source files or commit `.env` files with real credentials. Configure all sensitive values directly in the Render and Vercel Dashboards.

### A. Required Production Variables (Backend — Render)

| Variable Name | Description | Example / Format Placeholder |
| :--- | :--- | :--- |
| `MONGO_URI` | MongoDB Atlas cluster connection string with TLS and credentials | `mongodb+srv://<db-user>:<db-password>@<cluster>.mongodb.net/<database>?retryWrites=true&w=majority` |
| `JWT_SECRET` | HS512 secret key (`>= 64` bytes), must match Vercel `JWT_SECRET` exactly | `<secure-random-64-plus-bytes>` |
| `JWT_EXPIRATION` | JWT token validity lifetime in milliseconds (e.g. 24 hours = `86400000`) | `86400000` |
| `CAPTCHA_SECRET` | Dedicated HMAC secret for server-side contact/report CAPTCHA verification | `<secure-random-secret>` |
| `OTP_HMAC_SECRET` | Dedicated HMAC secret (`>= 32` bytes), distinct from `JWT_SECRET` and `CSRF_HMAC_SECRET` | `<secure-random-32-plus-bytes>` |
| `CSRF_HMAC_SECRET` | Dedicated HMAC secret (`>= 32` bytes) for signed session-bound CSRF tokens, distinct from `JWT_SECRET` and `OTP_HMAC_SECRET` | `<secure-random-32-plus-bytes>` |
| `INTERNAL_PROXY_SECRET` | Dedicated server-to-server secret (`>= 32` bytes) matching Vercel `INTERNAL_PROXY_SECRET`, distinct from all auth/HMAC secrets | `<secure-random-32-plus-bytes>` |
| `CLOUDINARY_CLOUD_NAME` | Cloudinary cloud identifier for PG listing & avatar image hosting | `<your-cloudinary-cloud-name>` |
| `CLOUDINARY_API_KEY` | Cloudinary REST API access key | `<your-cloudinary-api-key>` |
| `CLOUDINARY_API_SECRET` | Cloudinary API secret | `<your-cloudinary-api-secret>` |
| `ADMIN_EMAIL` | Default system administrator seed account email | `admin@studentpg.in` |
| `ADMIN_PASSWORD` | Strong password for the seeded administrator account | `<strong-admin-password>` |
| `FRONTEND_URL` | Canonical production frontend origin | `https://studentpg.in` |
| `CORS_ALLOWED_ORIGINS` | Exact allowed origins (no wildcards; credentials disabled under Option B) | `https://studentpg.in,https://www.studentpg.in` |
| `CSRF_ALLOWED_ORIGINS` | Exact allowed browser origins for backend `CsrfProtectionFilter` | `https://studentpg.in,https://www.studentpg.in` |

### B. Security & Runtime Variables (Backend — Render)

| Variable Name | Default Value | Description |
| :--- | :--- | :--- |
| `PORT` | `8080` | Server listening port (injected by Render) |
| `COOKIE_SECURE` | `true` | Enforces `Secure` flag on `Set-Cookie` for HTTPS production traffic |
| `COOKIE_SAME_SITE` | `Lax` | Host-only same-origin cookie policy (`Option B`) |
| `COOKIE_DOMAIN` | `""` | MUST stay empty for host-only cookies |
| `APP_RATE_LIMIT_TRUSTED_PROXIES` | `127.0.0.1/32,::1/128` | Explicit CIDR list for direct reverse proxies (Nginx/Docker). Wildcards (`0.0.0.0/0`, `::/0`) and DNS hostnames are ignored |
| `MONGO_AUTO_INDEX` | `false` | MUST remain `false` in production; create required unique/TTL/text indexes manually in Batch 5 |
| `BREVO_API_KEY` | `""` | Brevo REST API key for transactional emails and OTPs |
| `BREVO_SENDER_EMAIL` | `""` | Verified sender email address in Brevo |
| `BREVO_SENDER_NAME` | `StudentPG` | Sender display name for emails |
| `MAIL_HOST` | `smtp-relay.brevo.com` | SMTP host |
| `MAIL_PORT` | `587` | SMTP port (STARTTLS + JVM CA & hostname verification enforced) |
| `MAIL_USERNAME` | `""` | SMTP login account |
| `MAIL_PASSWORD` | `""` | SMTP password / master key |
| `MAIL_FROM` | `""` | Fallback sender address for SMTP |
| `SWAGGER_ENABLED` | `false` | Keep disabled in production |

### C. Required Variables (Frontend — Vercel)

| Variable Name | Value / Notes |
| :--- | :--- |
| `BACKEND_INTERNAL_URL` | `https://api.studentpg.in` (server-only; never prefixed with `NEXT_PUBLIC_`) |
| `NEXT_PUBLIC_SITE_URL` | `https://studentpg.in` |
| `NEXT_PUBLIC_APP_URL` | `https://studentpg.in` |
| `JWT_SECRET` | Exact match with Render `JWT_SECRET` (`>= 64` bytes, server-only) |
| `INTERNAL_PROXY_SECRET` | Exact match with Render `INTERNAL_PROXY_SECRET` (`>= 32` bytes, server-only) |
| `APP_ALLOWED_ORIGINS` | `https://studentpg.in,https://www.studentpg.in` |
| `AUTH_COOKIE_NAME` | `access_token` |
| `COOKIE_SECURE` | `true` |
| `COOKIE_SAME_SITE` | `Lax` |
| `COOKIE_DOMAIN` | `""` (empty for host-only cookies) |
| `TRUST_X_REAL_IP` | `false` (on Vercel, `x-vercel-forwarded-for` is trusted automatically when `VERCEL=1`) |

---

## 3. Operational Caveats & Migration Notes (Option B)

- **Upload Body Limit (`4 MB`):** Vercel Serverless Functions enforce a `4.5 MB` payload ceiling. StudentPG enforces `4 MB` total multipart body (`3.7 MB` / `3,900,000` bytes per file and aggregate) consistently across frontend, Next.js proxy, and Spring Boot backend. Signed direct-to-Cloudinary uploads can be evaluated as a separate future enhancement if larger files are ever needed.
- **Render Cold-Start & Vercel Timeouts:** Render free/starter instances may sleep and take 30–60s on first wake-up, which can exceed Vercel function execution timeouts on cold starts. Verify plan/keep-alive behavior in staging before launch.
- **Vercel Preview Deployments:** Preview URLs (`*.vercel.app`) are intentionally **not** whitelisted in `APP_ALLOWED_ORIGINS` / `CSRF_ALLOWED_ORIGINS`. Do not add wildcard patterns. Test authenticated/mutating flows against an explicit staging origin only.
- **Legacy `Domain` Cookie Migration & Forced Re-Login:** Earlier deployments may have issued `access_token` with `Domain=.studentpg.in` and `SameSite=None`. Switching to host-only `access_token` (`Domain` omitted, `SameSite=Lax`) requires existing users to re-login once. Browser cleanup for legacy domain-scoped cookies should be verified on staging (`studentpg.in` -> `www.studentpg.in` canonical redirect avoids split cookies).
- **Mandatory Staging Verification Items:**
  - Confirm `x-vercel-forwarded-for` -> `X-Client-IP` -> Render `ClientIpResolver` preserves distinct client IP buckets and ignores spoofed `X-Forwarded-For` / `Forwarded`.
  - Confirm `INTERNAL_PROXY_SECRET` rotation procedure and secret parity between Vercel and Render.
  - Confirm `Set-Cookie` headers (`access_token`, `csrf_token`) arrive without `Domain=`, with `Secure`, `SameSite=Lax`, and `HttpOnly` on `access_token` only.
  - Confirm direct requests to `https://api.studentpg.in` without same-origin CSRF headers return `403` and cross-origin credentialed CORS is rejected.
  - Confirm Brevo SMTP TLS certificate validation and Cloudinary upload/delete behavior on staging.

---

## 4. Health & Readiness Verification

- **Primary Health Check:** `GET /actuator/health` (HTTP 200 `{"status":"UP"}`)
- **Liveness Probe:** `GET /actuator/health/liveness`
- **Readiness Probe:** `GET /actuator/health/readiness`

No secrets, credentials, or internal environment configurations are exposed over these endpoints.
