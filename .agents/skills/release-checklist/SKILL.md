---
name: release-checklist
description: Pre-deployment verification, environment matrix (Vercel studentpg.in + Render api.studentpg.in + MongoDB Atlas), migration verification, and rollback checklist for StudentPG releases.
---

# StudentPG Release Checklist Skill

Complete every gate below before cutting a production release to **Vercel (`studentpg.in`)** and **Render (`api.studentpg.in`)**. Do NOT mark any item "Pass" unless the command or check was executed cleanly after the final commit.

## 1. Code & Test Gates (Clean Run After Final Commit)
- **Frontend (`D:\My-Project-Best-PG\frontend`):**
  1. `npm ci` exits `0`.
  2. `npm run lint` exits `0`.
  3. `npx tsc --noEmit` exits `0`.
  4. `npm test` (Vitest) passes `100%` of cases with zero skipped tests.
  5. `npm audit --omit=dev --audit-level=critical` exits `0` (review full `npm audit --omit=dev` advisories).
  6. `npm run build` exits `0` AND output explicitly lists **`ƒ Middleware`** (`src/middleware.ts` active).
- **Backend (`D:\My-Project-Best-PG\backend`):**
  1. Local Docker `mongo:7` is running on `127.0.0.1:27017` and test-isolation guard blocks live DBs (`TestMongoSafetyGuardTest` passes).
  2. `.\mvnw.cmd test` exits `0` with `0` errors and `0` failures across all JUnit + `@Nested` + `@DataMongoTest` suites.
  3. `.\mvnw.cmd clean package -DskipTests` exits `0` cleanly.

## 2. Deployment Environment Parity Matrix

### Render Backend (`api.studentpg.in`)
Verify ALL required environment variables are set (never commit values):
- `MONGO_URI` -> dedicated production MongoDB Atlas URI (`retryWrites=true&w=majority`). Note: rotate any credentials previously exposed in historical git commits!
- `MONGO_AUTO_INDEX` -> `false` in production (create/verify indexes via explicit runbook, not app boot).
- `JWT_SECRET` -> exact same 64+ byte random secret as Vercel frontend; `JWT_EXPIRATION` configured (`86400000` or shorter with refresh strategy).
- `CAPTCHA_SECRET` -> rotated random secret (`>= 32` chars).
- `COOKIE_SECURE=true`, `COOKIE_SAME_SITE=None`, `COOKIE_DOMAIN=` (empty, or explicitly validated host cookie strategy matching `api.studentpg.in` vs `studentpg.in`).
- `CORS_ALLOWED_ORIGINS=https://studentpg.in,https://www.studentpg.in`
- `FRONTEND_URL=https://studentpg.in`
- `CLOUDINARY_CLOUD_NAME`, `CLOUDINARY_API_KEY`, `CLOUDINARY_API_SECRET`
- `BREVO_API_KEY`, `BREVO_SENDER_EMAIL`, `BREVO_SENDER_NAME`, `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM`
- `ADMIN_EMAIL` & `ADMIN_PASSWORD` (rotate seeded admin password immediately after initial seed, or disable auto-seed in steady state).
- `SWAGGER_ENABLED=false` in production.

### Vercel Frontend (`studentpg.in`, `www.studentpg.in`)
Verify ALL required environment variables are set:
- `JWT_SECRET` -> **server-side only** (NO `NEXT_PUBLIC_` prefix!), identical to Render `JWT_SECRET`, using matching HS algorithm with `JwtService.java`.
- `NEXT_PUBLIC_API_URL=https://api.studentpg.in`
- `BACKEND_INTERNAL_URL=https://api.studentpg.in`
- `NEXT_PUBLIC_APP_URL=https://studentpg.in`
- Verify Vercel -> Render `X-Forwarded-For` / `RateLimiting` trusted proxy behavior if SSR route handlers proxy auth calls.

## 3. Database, Indexes & Schema Migration Check
1. Confirm MongoDB Atlas automated backups / snapshots are enabled before deploy.
2. Confirm no unapproved schema changes exist; if schema/pricing/fields changed, verify the **pre-approved migration script** ran safely and idempotently.
3. Verify required indexes exist (`pgs`: `[approvalStatus, city]`, `[city, gender, rent]`, `location` 2dsphere, text index; `owners`: unique `email` & case-insensitive lookup alignment; `notifications`: `[ownerId, createdAt]`; TTL indexes on `captcha_tokens` & `request_rate_limits`).

## 4. Smoke Verification & Rollback Plan
- **Post-Deploy Smoke Checks:**
  1. `GET https://api.studentpg.in/actuator/health` -> `200 {"status":"UP"}`.
  2. `GET https://studentpg.in/` -> `200`; `GET https://studentpg.in/admin` (unauthenticated) -> `307`/`302` redirect to `/admin/login`.
  3. Student search + PG detail page only return `APPROVED` PGs owned by `VERIFIED` owners with real room pricing.
  4. Owner login -> add PG before KYC -> stays hidden publicly (`404` on `/api/public/pg/{id}`) until Owner KYC `VERIFIED` AND PG `APPROVED`.
  5. Contact / Report Issue CAPTCHA end-to-end email delivery verified cleanly.
- **Rollback Plan:**
  1. **Vercel:** Instant rollback to previous immutable Deployment in Vercel Dashboard -> Deployments -> Promote Previous.
  2. **Render:** Rollback to prior Docker/commit deploy in Render Service -> Events/Deploys -> Rollback.
  3. **Database:** Never run destructive downward schema drops automatically; restore point-in-time snapshot on MongoDB Atlas if corrupted, or revert application code against additive backward-compatible fields.
