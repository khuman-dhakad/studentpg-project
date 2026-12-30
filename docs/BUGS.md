# StudentPG Bhopal — Phase 2 Bug Register (`docs/BUGS.md`)

- **Date:** 2026-12-26
- **Branch:** `fix/production-audit-and-fixes`
- **Mode:** Audit & Runtime Verification Only — **no source code modified or fixed**
- **Privacy & Live Safety:**
  - Zero connection to MongoDB Atlas (live DB blocked by Phase 1 isolation guard; runtime QA executed from empty scratch directory `qa-backend-cwd` with zero access to `backend/.env`).
  - Zero connection to user's personal Chrome profile. Browser QA ran in a brand-new temporary profile via installed Playwright Chromium (`C:\Users\hp\AppData\Local\ms-playwright\chromium-1255\chrome-win64\chrome.exe`, `--user-data-dir=<scratch>/qa-isolated-profile-*`, deleted automatically after exit).
  - Zero real emails sent (local mock Brevo sink captured `3` OTP emails on `http://127.0.0.1:19999/v3/smtp/email`).
  - Zero production Cloudinary uploads performed (dummy Cloudinary keys `disabled-qa-local`; fake PGs seeded with existing local `/areas/*.jpg` assets).

---

## 1. Classification Rule (Strict)

Per founder instruction:
- **`RUNTIME` | `CONFIRMED`:** Actually reproduced by executing the app (local MongoDB `7.0.50` `rs0` + Spring Boot + Next.js + mock Brevo), backend test suite (`88/88`), build, CLI audit, Node `jose` repro, Spring Boot boot probe, or isolated Chromium browser. (**30 bugs**)
- **`CODE` | `SUSPECTED`:** Identified from reading source code / git history / env key names, awaiting targeted reproduction (e.g., proxy route, Cloudinary cleanup, load profiling, container stack, dropdown logout click). (**10 bugs**)
- **`Not Verified`:** Flows still pending staging/external verification (see Section 6).

---

## 2. Phase 2 Execution Summary

| Check | Command / Runtime Probe | Exit / Status | Exact Observed Result |
| :--- | :--- | :---: | :--- |
| **Portable MongoDB `7.0.50` & `mongosh 2.14.4`** | Official `mongodb.com` ZIP downloads -> SHA-256 verified -> extracted to `D:\mongo` (no Windows service, no admin install) | `OK` | `mongodb-windows-x86_64-7.0.50.zip` (`639,190,593` B, SHA-256 `7f38e36c17d83b3cdb41298c559c6cff5175ca2e984d3a6618ba4ff0262e9868`, match `True`); `mongosh-2.14.4-win32-x64.zip` (`63,613,199` B, SHA-256 `9b7123c2992a289632d0f15ad4d2c16dc71d2208a86e953d17afde5eb85fd7bf`, match `True`). `mongod` initialized replica set `rs0` on `127.0.0.1:27017` (`D:\mongo\data`, `{ ok: 1 }`). |
| **Backend Tests (`.\mvnw.cmd test`)** | Unmodified shell (`MONGO_URI` unset, `backend/.env` present) against local `127.0.0.1:27017` `rs0` | `0` | **`Tests run: 88, Failures: 0, Errors: 0, Skipped: 0`**, `BUILD SUCCESS` (`Total time: 40.534 s`). Includes `ContactControllerAtomicityTest` (`3/3`) and `TestMongoSafetyGuardTest` (`2/2`, loaded `src/test/resources/.env.test.nonexistent`). |
| **Frontend Lint / TSC / Test** | `npm run lint`, `npx tsc --noEmit`, `npm test` | `0` | Lint `0`, TSC `0`, Vitest `6/6` files (`36/36` tests passed). |
| **Frontend Build** | `npm run build` | `0` | **49/49 routes generated.** **No `ƒ Middleware` bundle emitted.** |
| **Frontend Audit** | `npm audit --omit=dev` | `1` | **4 vulnerabilities (2 moderate, 2 high):** `postcss <=8.5.22` (high, nested in `next`), `semver 7.0.0 - 7.8.5` (moderate), `zod <4.6.6` (high). |
| **SSR Route-Guard Probe** | `http://127.0.0.1:3000` (unauthenticated, redirects disabled) | `0` | `/`, `/admin`, `/owner/dashboard`, `/owner/add-pg`, `/api/auth/session`, `/support`, `/search?saved=true`, `/auth/login` all returned **`HTTP 200`** (no server-side redirect). |
| **JWT Mismatch Repro (`jose` + Backend Login)** | Node `jose` (`HS512` vs `HS256`) + `POST /api/auth/owner/login` & `/api/auth/admin/login` | `0` | `HS256_VERIFY=REJECTED ERR_JOSE_ALG_NOT_ALLOWED`; `HS512_VERIFY=ACCEPTED`. Live backend cookies emit JWT header `eyJhbGciOiJIUzUxMiJ9` (`HS512`, token payload/signature masked). |
| **Isolated Full-Stack API QA** | `phase2_runtime_api_qa.js` against `studentpg_phase2_qa` (`rs0`), mock Brevo (`:19999`), dummy Cloudinary, fake admin & 3 fake owners (`qa-verified`, `qa-unverified`, `qa-rejected`), 5 seeded fake PGs | `0` | `mockBrevoCapturedCount: 3` (all OTPs captured locally, `0` real emails). Reproduced `BUG-004`, `BUG-005`, `BUG-009`, `BUG-010`, `BUG-011`, `BUG-012`, `BUG-013`, `BUG-014`, `BUG-015`, `BUG-016`, `BUG-021`, `BUG-028`, `BUG-038`. Contact CAPTCHA endpoint returned `200`; bad CAPTCHA returned `400`. |
| **Isolated Chromium Public QA** | `chromium-1255` headless, clean temp `--user-data-dir`, `12` pages x `4` viewports (`320`, `390`, `768`, `1440`) | `0` | Zero horizontal document scroll (`scrollWidth === innerWidth`) across all 48 checks, **but `320px` hero visually clips image, placeholder & `Filters` pill** (`home_320x667.png`). Unauthenticated `/admin` client-redirected after failed `GET http://localhost:8080/api/auth/session`; `/owner/dashboard` fired failing fetch before redirecting; `/search?saved=true` ignored `saved=true`; `/search?q=<script>alert(1)</script>` produced 0 alerts/errors; `/support` does NOT render `SupportContactCard`. |
| **Isolated Chromium Authenticated QA** | `phase2_auth_browser_qa.js` (Student, Unverified Owner, Verified Owner, Admin) | `0` | Captured screenshots in `scratch/phase2-auth-screenshots/`: `student_search_1440.png` (`1/0` badge + unverified owner PG shown as `✓ Verified`), `pg_details_1440.png` (`₹10,000`/`₹8,000`/`₹6,560` + `24x7 Security` with `powerBackup=false`), `owner_settings_submit.png` (`Validation Failed`), `admin_logged_in_1440.png` (fake KPI deltas, overlapping bottom panels, `Appro...` truncation, bell badge `5` with `403` network error), `admin_pg_listings_empty.png` (`No Listings Found` despite 5 DB PGs). |

### Seeded Fake QA Records (`studentpg_phase2_qa`, local only)
- **Fake Admin:** `qa-admin@example.local` (`ROLE_ADMIN`)
- **Fake Owners (OTP-verified via mock Brevo):** `qa-verified@example.local` (`6b2e91876c2290b0c08f3bb0`, `VERIFIED`), `qa-unverified@example.local` (`6b2e91886c2290b0c08f3bb1`, `NOT_VERIFIED`), `qa-rejected@example.local` (`6b2e91896c2290b0c08f3bb2`, `REJECTED`)
- **Fake PGs:**
  - `660000000000000000000001`: `QA Verified Sunrise Boys PG` (`APPROVED`, verified owner, `MALE`, `rent=8000`, `powerBackup=false`, 5 images)
  - `660000000000000000000002`: `QA LEAK Unverified Owner PG` (`APPROVED`, `NOT_VERIFIED` owner, `FEMALE`, `rent=6000`, 5 images)
  - `660000000000000000000003`: `QA Pending Review PG` (`PENDING`, verified owner, 5 images)
  - `660000000000000000000004`: `QA Zero Image PG` (`APPROVED`, verified owner, `MALE`, `rent=5500`, `images=[]`)
  - `660000000000000000000005`: `QA Cache Test PG` (`APPROVED`, `qa-rejected` initially `PENDING`, `images=[]`)

---

## 3. Bug Register Summary Table (`40` Bugs: `30 RUNTIME | CONFIRMED`, `10 CODE | SUSPECTED`)

| ID | Sev | Evidence | Status | Title |
| :--- | :---: | :---: | :---: | :--- |
| `BUG-001` | P0 | `RUNTIME` | **CONFIRMED** | Next.js Edge middleware misplaced (`frontend/middleware.ts`) — SSR returns `200`, dashboard fires fetch before client redirect |
| `BUG-002` | P0 | `RUNTIME` | **CONFIRMED** | JWT algorithm mismatch (`HS256` in `jose` rejects `HS512` token emitted by backend) |
| `BUG-003` | P0 | `CODE` | SUSPECTED | Missing `JWT_SECRET` in `frontend/.env` and `docker-compose.yml` |
| `BUG-004` | P0 | `RUNTIME` | **CONFIRMED** | Backend public queries leak `APPROVED` PG of `NOT_VERIFIED` owner with green `✓ Verified` badge |
| `BUG-005` | P0 | `RUNTIME` | **CONFIRMED** | Pre-KYC PG submission blocked (`400`) in backend and `/owner/add-pg` UI |
| `BUG-006` | P0 | `RUNTIME` | **CONFIRMED** | Backend boot crash (`PlaceholderResolutionException`) when `CAPTCHA_SECRET` is missing from `backend/.env` |
| `BUG-007` | P0 | `CODE` | SUSPECTED | Historical secrets committed in git history (`MONGO_URI`, `CAPTCHA_SECRET` fallback) |
| `BUG-008` | P0 | `RUNTIME` | **CONFIRMED** | Fake synthetic room-type pricing (`₹10,000` / `₹8,000` / `₹6,560` via `1.25x` / `0.82x` multipliers) |
| `BUG-009` | P1 | `RUNTIME` | **CONFIRMED** | Auth rate-limit bypass via rotating left-most `X-Forwarded-For` (`13 x 401`, no `429`) |
| `BUG-010` | P1 | `RUNTIME` | **CONFIRMED** | `AdminService` missing `@CacheEvict` on owner KYC reject/approve (PG still returned `200` after DB `REJECTED`) |
| `BUG-011` | P1 | `RUNTIME` | **CONFIRMED** | Admin PG table shows `"No Listings Found"` despite 5 PGs in DB (`Page<PG>` vs `PG[]` mismatch) |
| `BUG-012` | P1 | `RUNTIME` | **CONFIRMED** | `PGService` returns validation/auth errors inside HTTP `201` / `200` `MessageResponse(true, ...)` |
| `BUG-013` | P1 | `RUNTIME` | **CONFIRMED** | `OwnerService` email change keeps `emailVerified=true`, `tokenVersion=0`, old JWT still `200` (plus 8 case-sensitive `findByEmail()` calls) |
| `BUG-014` | P1 | `RUNTIME` | **CONFIRMED** | `/owner/settings` profile update fails with `400 Validation Failed` (omits required `email` & `whatsappNumber`) |
| `BUG-015` | P1 | `RUNTIME` | **CONFIRMED** | `POST /api/owner/profile-image` JSON->multipart mismatch returns `500` (`415` masked by `GlobalExceptionHandler`) |
| `BUG-016` | P1 | `RUNTIME` | **CONFIRMED** | `POST /api/owner/pgs/[id]/images` returns `500` (`415` masked) + `DELETE` double-nests `MessageResponse` |
| `BUG-017` | P1 | `CODE` | SUSPECTED | Login proxy routes split `Set-Cookie` on `,`, emit duplicate cookies, and are bypassed by forms |
| `BUG-018` | P1 | `CODE` | SUSPECTED | Orphaned Cloudinary images on PG delete |
| `BUG-019` | P3 | `CODE` | SUSPECTED | Unused dead component `SupportContactCard` contains fake local submit stub *(not rendered on `/support`)* |
| `BUG-020` | P1 | `RUNTIME` | **CONFIRMED** | Hardcoded fake KPI deltas (`12%`/`8%`/`15%`/`5 new today`) rendered live in Admin Dashboard |
| `BUG-021` | P1 | `RUNTIME` | **CONFIRMED** | `GET /api/search?q=Bhopal&gender=FEMALE&maxRent=5000` ignores filters and returns `MALE` / `₹8,000` PGs |
| `BUG-022` | P2 | `RUNTIME` | **CONFIRMED** | Blocking synchronous TTL `createIndex` calls in `ContactController.@PostConstruct` (`66.758s` hang when DB unreachable) |
| `BUG-023` | P2 | `CODE` | SUSPECTED | `AdminLogoutButton` redirects admins to `/owner/login` *(dropdown click not exercised in QA script)* |
| `BUG-024` | P2 | `RUNTIME` | **CONFIRMED** | `/owner/add-pg` advances past empty Step 1 straight to Step 2 (`edit-pg` defaults `roomType` to `'Single Sharing'`) |
| `BUG-025` | P2 | `RUNTIME` | **CONFIRMED** | `OwnerHeader` shows `"Pending Verification"` for `NOT_VERIFIED` owner |
| `BUG-026` | P2 | `RUNTIME` | **CONFIRMED** | `AdminDashboardView` overlaps bottom panels (`col75`/`col45` invalid spans), dead time-range filter, `404` preview link, missing Reject, `Appro...` truncation |
| `BUG-027` | P2 | `CODE` | SUSPECTED | N+1 `ownerRepository.findById` query & `pgRepository.findAll()` scan in `AdminService.getDashboardOverview()` |
| `BUG-028` | P2 | `RUNTIME` | **CONFIRMED** | `DELETE /api/notifications/dummy-id` proxy returns `404` (missing route) & `PATCH .../read` swallows errors |
| `BUG-029` | P2 | `RUNTIME` | **CONFIRMED** | Saved / Wishlist incomplete (`/search?saved=true` ignored at runtime; heart state ephemeral in code) |
| `BUG-030` | P2 | `RUNTIME` | **CONFIRMED** | Admin `Students` tab renders static placeholder (`Reports`, `Enquiries`, `Users`, `Settings` also placeholders in code) |
| `BUG-031` | P2 | `RUNTIME` | **CONFIRMED** | Production dependency advisories from `npm audit --omit=dev` (2 moderate, 2 high) |
| `BUG-032` | P2 | `CODE` | SUSPECTED | Deployment config mismatches (`nginx.conf`, `Dockerfile`, `docker-compose.yml`) |
| `BUG-033` | P3 | `RUNTIME` | **CONFIRMED** | `PGCard` visibly displays **`1/0`** counter on `QA Zero Image PG` (`images=[]`) |
| `BUG-034` | P3 | `RUNTIME` | **CONFIRMED** | `PGDetailsView` visibly renders `"24x7 Security"` even when `powerBackup=false` |
| `BUG-035` | P3 | `RUNTIME` | **CONFIRMED** | Unverified marketing claims rendered live on `/` (`50,000+`), `/owner/login` (`50K+`, `10K+`, `100+`, `24/7`), plus code hits in `/owner/register`, `/about`, `app/page.tsx` |
| `BUG-036` | P3 | `CODE` | SUSPECTED | Browser `alert()` used on owner dashboard delete failure |
| `BUG-037` | P3 | `CODE` | SUSPECTED | Duplicate unused Next.js mail/admin proxy routes & stray artifacts (`PROJECT_AUDIT.md` Section 6) |
| `BUG-038` | P3 | `RUNTIME` | **CONFIRMED** | Proxy overwrites backend `401` JSON message (`Authentication required`) with generic string |
| `BUG-039` | P2 | `RUNTIME` | **CONFIRMED** | Homepage `320px` mobile hero visually clips student photo, search placeholder, and `Filters` pill |
| `BUG-040` | P2 | `RUNTIME` | **CONFIRMED** | **NEW:** `/admin` calls owner-only `GET /api/notifications/unread-count` -> **`403`**, falls back to hardcoded bell badge **`5`** |

---

## 4. Detailed Findings (`BUG-001` – `BUG-040`)

### P0 — Production & Security Blockers

#### `BUG-001` — Next.js Edge Middleware Misplaced & Ignored (`middleware.ts` Outside `src/`)
- **Severity:** P0 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/middleware.ts:1-92`
- **Evidence:** `npm run build` omits `ƒ Middleware`. Unauthenticated probes to `/admin`, `/owner/dashboard`, `/owner/add-pg` all returned `HTTP 200`. Isolated Chromium showed `/owner/dashboard` mounted and logged `Failed to load owner listings: Error: Failed to fetch listings` before client-redirecting to `/owner/login`, and `/admin` fired `GET http://localhost:8080/api/auth/session` before redirecting to `/admin/login`.
- **Fix Plan:** Move to `frontend/src/middleware.ts` together with `BUG-002` and `BUG-003`; confirm `ƒ Middleware` appears in `next build` and server returns `307`/`302` before SSR render.

#### `BUG-002` — JWT Signing Algorithm Mismatch (`HS256` Frontend vs `HS512` Backend)
- **Severity:** P0 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/auth/jwt.ts:47-53`, `backend/src/main/java/com/studentpg/security/jwt/JwtService.java:66,121-127`
- **Evidence:** Node `jose` repro gave `HS256_VERIFY=REJECTED ERR_JOSE_ALG_NOT_ALLOWED` vs `HS512_VERIFY=ACCEPTED`. Real backend login cookies from `POST /api/auth/admin/login` and `/api/auth/owner/login` carry JWT header `eyJhbGciOiJIUzUxMiJ9` (`HS512`; payload & signature `***MASKED***`).
- **Fix Plan:** Pin matching explicit `HS512` algorithm in both `JwtService.java` and `frontend/src/auth/jwt.ts` with a cross-runtime test.

#### `BUG-003` — Missing `JWT_SECRET` in `frontend/.env` & `docker-compose.yml`
- **Severity:** P0 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting runtime verification once middleware runs)*
- **Location:** `frontend/src/auth/jwt.ts:13-23`, `frontend/.env` *(key names only)*, `docker-compose.yml:47-51`
- **Evidence:** `frontend/.env` holds legacy `COOKIE_SECRET` instead of `JWT_SECRET` (and lacks `BACKEND_INTERNAL_URL`, `NEXT_PUBLIC_APP_URL`); `docker-compose.yml:47-51` omits `JWT_SECRET`. `jwt.ts:16-20` throws when unset.
- **Fix Plan:** Supply identical server-side `JWT_SECRET` (never `NEXT_PUBLIC_`) across Vercel, Render, local `frontend/.env`, and `docker-compose.yml`.

#### `BUG-004` — Backend Missing Public Visibility Double Gate (`APPROVED` AND Owner `VERIFIED` & `active`)
- **Severity:** P0 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/java/com/studentpg/modules/student/service/StudentService.java:61-66,82,158-174,189-193,214-218,233-237,263-264,328-331`, `backend/src/main/java/com/studentpg/modules/search/service/SearchService.java:50,56`
- **Evidence (`phase2_runtime_api_report.json` + `student_search_1440.png`):**
  - `listContainsUnverifiedOwnerPg: true`
  - `leakDetailStatus: 200`, `leakDetailName: "QA LEAK Unverified Owner PG"` (owned by `NOT_VERIFIED` owner `6b2e91886c2290b0c08f3bb1`)
  - Browser `/search` rendered `QA LEAK Unverified Owner PG` publicly with a green **`✓ Verified`** badge.
  - Related detail anomaly: direct backend `GET /api/student/pgs/660000000000000000000003` (`PENDING` PG) returned **`HTTP 200`** with empty body (Next.js `/pg/660000000000000000000003` rendered `404 ERROR`).
- **Fix Plan:** Enforce `pg.approvalStatus == APPROVED && owner.verificationStatus == VERIFIED && owner.active == true` on every public query and detail lookup on the backend, and return HTTP `404` when a PG is not publicly visible.

#### `BUG-005` — Pre-KYC PG Submission Blocked (Contradicts Confirmed Founder Rule)
- **Severity:** P0 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/java/com/studentpg/modules/pg/service/PGService.java:125-127`, `frontend/src/app/owner/add-pg/page.tsx:233-244`
- **Evidence:** Calling PG creation as `qa-unverified@example.local` returned **`400`** `{"success":false,"status":400,"message":"Please verify yourself, then list your PG."}`. Browser `/owner/add-pg` blocked the form with `"Please verify yourself first"`.
- **Fix Plan:** Allow verified-email owners to submit `PENDING` PGs pre-KYC with an informational banner, enforcing public visibility exclusively via `BUG-004`.

#### `BUG-006` — Backend Fails Boot When `CAPTCHA_SECRET` Is Missing in `backend/.env`
- **Severity:** P0 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/resources/application.properties:120`, `backend/src/main/java/com/studentpg/modules/app/controller/ContactController.java:61-62,79-81`, `backend/.env` *(key names only)*
- **Evidence:** Boot Probe 1 crashed with `PlaceholderResolutionException: Could not resolve placeholder 'CAPTCHA_SECRET'`. Key-name audit confirms `CAPTCHA_SECRET` is absent from local `backend/.env`. (With dummy `CAPTCHA_SECRET` supplied in scratch QA, `GET /api/public/captcha` returned `200` and bad CAPTCHA returned `400`.)
- **Fix Plan:** Set a rotated random `CAPTCHA_SECRET` (>= 32 chars) in local `backend/.env`, Render, and Docker `.env`.

#### `BUG-007` — Historical Secrets Committed in Git History (`MONGO_URI` & `CAPTCHA_SECRET`)
- **Severity:** P0 | **Evidence:** `CODE` | **Status:** SUSPECTED *(git-history scan found literals; live credential validity intentionally untested)*
- **Location:** `backend/src/main/resources/application.properties` (commits `190f1b4`, `24f8ba2` Atlas `MONGO_URI`; `685958e`..pre-`b46f5bb` CAPTCHA fallback literal; removed in `bcb6a26`, `b46f5bb`). Zero secret values printed.
- **Fix Plan:** Founder manually rotates MongoDB Atlas credentials and `CAPTCHA_SECRET` before production launch.

#### `BUG-008` — Fake Synthetic Room-Type Prices (`1.25x` / `0.82x` Multipliers)
- **Severity:** P0 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/pg/PGDetailsView.tsx:201-218`
- **Evidence (`phase2_auth_browser_report.json` + `pg_details_1440.png`):** On `/pg/660000000000000000000001` (DB `rent=8000`), UI rendered: `Single Room ₹10,000 / month` (`1.25x`), `DOUBLE Sharing ₹8,000 / month`, `Triple Sharing ₹6,560 / month` (`0.82x`).
- **Fix Plan:** Present additive DB schema **migration plan** for founder approval first; then persist and render genuine per-room prices only.

---

### P1 — Critical Functional & Security Bugs

#### `BUG-009` — Auth Rate-Limit Bypass via Left-Most `X-Forwarded-For` Spoofing & Broad RFC1918 Trust
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/java/com/studentpg/security/filter/AuthRateLimitingFilter.java:116-124,142-149`
- **Evidence (`phase2_runtime_api_report.json`):**
  - 13 login requests with rotating `X-Forwarded-For: 203.0.113.<i>, 10.0.0.1`: `[401, 401, 401, 401, 401, 401, 401, 401, 401, 401, 401, 401, 401]` (`saw429WithRotatingXff: false`).
  - 12 login requests with fixed `X-Forwarded-For: 203.0.113.250`: `[401 x10, 429, 429]` (`saw429WithSameXff: true`).
- **Fix Plan:** Trust only configured proxy IPs/CIDRs and parse client IP right-to-left skipping trusted hops; add spoofed-header regression tests.

#### `BUG-010` — `AdminService` Missing `@CacheEvict` on Owner KYC Approve / Reject
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/java/com/studentpg/modules/admin/service/AdminService.java:140-165`
- **Evidence (`phase2_runtime_api_report.json` + `student_search_1440.png`):** For `QA Cache Test PG` (`660000000000000000000005`), `beforeStatus: 200` -> `rejectKycStatus: 200` -> DB confirmed `dbOwnerVerificationStatus: "REJECTED"` -> **`afterStatus: 200`** (`afterOwnerVerificationField: null`), and card remained visible in `/search`.
- **Fix Plan:** Add `@CacheEvict(..., allEntries = true)` to both `approveOwnerVerification` and `rejectOwnerVerification` + regression test.

#### `BUG-011` — Admin PG Listings & Approvals Table Always Empty (`Page<PG>` vs `PG[]` Mismatch)
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/java/com/studentpg/modules/admin/controller/AdminController.java:51-83,152-153`, `frontend/src/features/admin-dashboard/api/adminApi.ts:23-35`, `frontend/src/app/admin/page.tsx:36,44-48`
- **Evidence (`phase2_runtime_api_report.json` + `admin_pg_listings_empty.png`):** Backend returned `allPgsIsArray: false`, `allPgsHasContentArray: true`, `allPgsTotalElements: 4`, `pendingIsArray: false`, `pendingHasContentArray: true`. Admin UI displayed `"No Listings Found"` across `ALL`, `PENDING`, `APPROVED`, `REJECTED` despite 5 real PGs in DB.
- **Fix Plan:** Align contract (`PagedResponse<PG>` / unwrap `.content`) and wire real table pagination.

#### `BUG-012` — `PGService.addPG` / `updatePG` / `deletePG` Return Errors Inside HTTP `201` / `200`
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/java/com/studentpg/modules/pg/service/PGService.java:111-113,129-131,157-160,239-241,303-308,755-762`, `backend/src/main/java/com/studentpg/modules/pg/controller/PGController.java:49-56,93-102,109-117`
- **Evidence (`phase2_runtime_api_report.json`):**
  - `addWith1ImageStatus: 201`, body: `{"success":true,"message":"At least 5 images are required."}`
  - `deleteMissingStatus: 200`, body: `{"success":true,"message":"PG not found or access denied."}`
- **Fix Plan:** Throw mapped exceptions producing truthful HTTP `400`/`403`/`404` responses via `GlobalExceptionHandler`.

#### `BUG-013` — `OwnerService` Unsafe Email Edit Without Revocation & Case-Sensitive `findByEmail()`
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/java/com/studentpg/modules/owner/service/OwnerService.java:101,139,205,251,429,442,509,614`, `frontend/src/app/owner/profile/page.tsx:563-584`
- **Evidence (`phase2_runtime_api_report.json`):**
  - `emailChangeStatus: 200`; DB saved `email: "qa-changed@example.local"` while keeping `emailVerified: true` and `tokenVersion: 0`.
  - **`oldJwtStatusAfterEmailChange: 200`** (old session JWT was NOT revoked; email restored afterward).
  - Note: `forgotPasswordUppercaseStatus: 200` returned `"Please wait before requesting another code."`, confirming `forgotPassword` normalized email lowercase before lookup; 8 other `findByEmail()` calls remain case-sensitive.
- **Fix Plan:** Replace remaining `findByEmail()` calls with `findByEmailIgnoreCase()`; require OTP re-verification and bump `tokenVersion` on email change.

#### `BUG-014` — `/owner/settings` Profile Update Fails Validation (Missing `email` & `whatsappNumber`)
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/app/owner/settings/page.tsx:73-77`, `backend/src/main/java/com/studentpg/modules/owner/dto/request/UpdateOwnerProfileRequest.java:18-35`
- **Evidence (`owner_settings_submit.png` + `phase2_runtime_api_report.json`):** `PUT /api/owner/profile` returned **`400`** `{"status":400,"message":"Validation Failed","errors":{"whatsappNumber":"WhatsApp number is required","email":"Email is required"}}` and UI displayed a red **`Validation Failed`** banner.
- **Fix Plan:** Send full required DTO fields or introduce a dedicated partial-update DTO.

#### `BUG-015` — Next.js Proxy `POST /api/owner/profile-image` JSON->Multipart Mismatch (Returns `500`)
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/app/api/owner/profile-image/route.ts:10-12`, `backend/src/main/java/com/studentpg/modules/owner/controller/OwnerController.java:193-207`, `GlobalExceptionHandler`
- **Evidence (`phase2_runtime_api_report.json`):** Returned **`500`** `{"status":500,"message":"Internal server error."}` instead of `415` because `GlobalExceptionHandler` masks `HttpMediaTypeNotSupportedException` as `500`.
- **Fix Plan:** Forward `FormData` multipart upload, unwrap `MessageResponse`, and map `HttpMediaTypeNotSupportedException` to HTTP `415` in `GlobalExceptionHandler`.

#### `BUG-016` — Next.js Proxy `POST /api/owner/pgs/[id]/images` Returns `500` + Double-Nested Responses
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/app/api/owner/pgs/[id]/images/route.ts:10-16,46-54`, `frontend/src/app/api/owner/pgs/[id]/route.ts:28-33,46-51`, `frontend/src/app/api/owner/profile/route.ts:25-29`, `backend/src/main/java/com/studentpg/modules/pg/controller/PGController.java:93-102,156-168`
- **Evidence (`phase2_runtime_api_report.json`):**
  - `postImagesJsonStatus: 500`, `{"status":500,"message":"Internal server error."}` (`415` masked).
  - `deleteMissingProxyStatus: 200`, `{"message":{"success":true,"message":"PG not found or access denied."}}` (double-nested `MessageResponse`).
- **Fix Plan:** Align proxy content types, add missing `PUT /{pgId}/images` proxy, and unwrap response shapes cleanly.

#### `BUG-017` — Login Proxy Routes Split `Set-Cookie` on `,` & Emit Duplicate Conflicting Cookies (Unused by Login Forms)
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(proxy split path not runtime-reproduced)*
- **Location:** `frontend/src/app/api/auth/owner/login/route.ts:8-25,65-78`, `frontend/src/app/api/auth/admin/login/route.ts:8-25,61-74`, `frontend/src/api/backendClient.ts:15-23`, `frontend/src/auth/cookies.ts:21-29`, `frontend/src/features/auth/components/OwnerLoginForm.tsx:9,15`, `frontend/src/features/auth/components/AdminLoginForm.tsx:4,11`
- **Evidence:** Direct backend `POST /api/auth/owner/login` on HTTP localhost emitted `setCookieCount: 1` (`SameSite=lax`). The Next.js login proxy `Set-Cookie.split(',')` path is bypassed by the login forms and remains code-level suspected.
- **Fix Plan:** Unify on one role-checked login path emitting a single cookie compatible with Render HTTPS (`SameSite=None; Secure`) and localhost HTTP (`SameSite=Lax; Secure=false; Domain=`).

#### `BUG-018` — Orphaned Cloudinary Assets on PG Delete
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(dummy Cloudinary keys used in QA)*
- **Location:** `backend/src/main/java/com/studentpg/modules/pg/service/PGService.java:745-770`, `backend/src/main/java/com/studentpg/modules/admin/service/AdminService.java:861-876`
- **Fix Plan:** Invoke `cloudinaryService.deleteImage(...)` on PG deletion (logging failures for retry cleanup).

#### `BUG-020` — Hardcoded Fake KPIs & Fallbacks in Admin Dashboard
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/admin/AdminDashboardView.tsx:197,216,235,254`, `frontend/src/app/admin/page.tsx:38-39,183`
- **Evidence (`admin_logged_in_1440.png` + `phase2_auth_browser_report.json`):** Real counts (`5` PGs, `3` Owners, `0` Students, `1` Pending) rendered alongside hardcoded fake deltas: `↑ 12% from last month`, `↑ 8% from last month`, `↑ 15% from last month`, `↑ 5 new today`.
- **Fix Plan:** Render genuine backend values only or hide delta badges until real trend deltas are calculated.

#### `BUG-021` — Search Keyword Drops Structured Filters & Hardcodes `sortBy=rent`
- **Severity:** P1 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/app/(public)/search/page.tsx:49,68-72`, `backend/src/main/java/com/studentpg/modules/search/service/SearchService.java:32-63`
- **Evidence (`phase2_runtime_api_report.json`):** `GET /api/search?q=Bhopal&gender=FEMALE&maxRent=5000` returned `["QA Verified Sunrise Boys PG (MALE, 8000)", "QA Zero Image PG (MALE, 5500)", "QA LEAK Unverified Owner PG (FEMALE, 6000)"]`, ignoring both `gender` and `maxRent`.
- **Fix Plan:** Combine keyword + structured filters + allowed sort keys in one backend query path.

---

### P2 — Important Functional, Responsive & Performance Bugs

#### `BUG-022` — Blocking Synchronous TTL Index Creation in `ContactController.@PostConstruct`
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/java/com/studentpg/modules/app/controller/ContactController.java:77-108`
- **Evidence:** Boot Probe 2 hung `66.758s` on two synchronous 30s MongoDB `createIndex` timeouts on startup.
- **Fix Plan:** Move TTL index management out of synchronous `@PostConstruct` startup hooks.

#### `BUG-023` — `AdminLogoutButton` Redirects Admins to `/owner/login`
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(QA script did not open header dropdown before clicking Logout; `adminLogoutFinalUrl` remained `/admin`)*
- **Location:** `frontend/src/features/auth/components/AdminLogoutButton.tsx:35`
- **Fix Plan:** Redirect to `ROUTES.ADMIN.LOGIN` and reset RTK Query state.

#### `BUG-024` — Multi-Step PG Wizards Skip Validation & `edit-pg` Defaults `roomType` to `'Single Sharing'`
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/app/owner/add-pg/page.tsx:142-149`, `frontend/src/app/owner/edit-pg/[id]/page.tsx:123,372-378`
- **Evidence (`phase2_auth_browser_report.json`):** As `qa-verified@example.local`, clicking Next on an empty Step 1 of `/owner/add-pg` advanced straight to **`2. Amenities`** (`advancedPastStep1Empty: true`).
- **Fix Plan:** Enforce per-step validation and canonical backend enum values.

#### `BUG-025` — `OwnerHeader` Shows `"Pending Verification"` for `NOT_VERIFIED` & `REJECTED`
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/owner/OwnerHeader.tsx:118-122`
- **Evidence (`phase2_auth_browser_report.json`):** `ownerHeaderUnverified.showsPendingVerification: true` for `NOT_VERIFIED` owner `qa-unverified@example.local`.
- **Fix Plan:** Render accurate badge/status text for every `VerificationStatus`.

#### `BUG-026` — `AdminDashboardView` Overlapping Bottom Panels, Dead Time-Range Filter, 404 Preview, Missing Reject & Truncation
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/admin/AdminDashboardView.tsx:288-307,393,482-488,519`
- **Evidence (`admin_logged_in_1440.png` + `phase2_auth_browser_report.json`):**
  - `Pending Approvals` and `Top Localities` collapsed into narrow overlapping columns (`col75GridColumn: "auto"`, `col45GridColumn: "auto"`).
  - Time-range dropdown fired `0` requests (`timeRangeRequestsFired: 0`).
  - Pending `"View"` link pointed to `/pg/660000000000000000000003` (renders `404 ERROR`).
  - No Reject button in overview (`hasRejectInOverview: false`).
  - Donut chart legend truncated `"Approved"` to **`"Appro... 4 (80%)"`**.
- **Fix Plan:** Replace invalid `lg:col-span-7.5`/`4.5` with `7`/`5`, connect range filter, add admin preview modal for `PENDING` PGs, add inline Reject, and widen legend layout.

#### `BUG-027` — N+1 Query & Full-Collection Scan in `AdminService.getDashboardOverview()`
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(not load-profiled)*
- **Location:** `backend/src/main/java/com/studentpg/modules/admin/service/AdminService.java:692,756-762`
- **Fix Plan:** Replace `findAll()` + loop `findById()` with MongoDB aggregation and `findAllById()`.

#### `BUG-028` — Missing `DELETE /api/notifications/[id]` Proxy & Error Swallowing on `PATCH .../read`
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/features/notification/api/notificationApi.ts:71-84`, `frontend/src/app/api/notifications/[id]/read/route.ts:46-53`
- **Evidence (`phase2_runtime_api_report.json`):** `DELETE /api/notifications/dummy-id` proxy returned **`404`**.
- **Fix Plan:** Add `DELETE` proxy handler (or standardize direct API path) and propagate real HTTP status codes.

#### `BUG-029` — Saved / Wishlist Feature Incomplete (`?saved=true` Ignored & Ephemeral Heart State)
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/layout/BottomNav.tsx:39-42`, `frontend/src/app/(public)/search/page.tsx:21-44`, `frontend/src/components/pg/PGCard.tsx:18,84-95`
- **Evidence:** `/search?saved=true` returned `hasSavedHeading: false` and rendered the standard search view. `PGCard.tsx:18` stores `isLiked` in ephemeral `useState(false)`.
- **Fix Plan:** Implement persistent wishlist filtering for `?saved=true` or hide the Saved link until v1.1.

#### `BUG-030` — Five Admin Sidebar Views Are Static Placeholder Cards
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED** *(Students tab runtime-verified; 4 others code-verified)*
- **Location:** `frontend/src/app/admin/page.tsx:173-286`
- **Evidence (`phase2_auth_browser_report.json`):** Clicking `Students` rendered static card: `"Student Directory & Inquiries — Active students browsing PGs across Bhopal (0 students recorded). Direct student account management module is active."` (`Reports`, `Enquiries`, `Users`, `Settings` are static placeholders in code).
- **Fix Plan:** Hide unbuilt tabs for v1 or implement real API-backed views.

#### `BUG-031` — Production Vulnerability Advisories (`zod`, `postcss` in `next`, `semver`)
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/package.json`, `frontend/package-lock.json`
- **Evidence:** `npm audit --omit=dev` exited `1` reporting `4 vulnerabilities (2 moderate, 2 high)`: `postcss <=8.5.22` (high, nested in `next`), `semver 7.0.0 - 7.8.5` (moderate), `zod <4.6.6` (high).
- **Fix Plan:** Patch `semver` safely; enforce server-side bounds mitigation for `zod` (keeping 3.x lock) and monitor Next `15.x` patch releases.

#### `BUG-032` — Deployment Config Mismatches (`nginx.conf`, `Dockerfile`, `docker-compose.yml`)
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(container stack not booted)*
- **Location:** `backend/nginx.conf:46`, `backend/Dockerfile:4,20,35`, `docker-compose.yml:47-51`, `backend/pom.xml:18`
- **Fix Plan:** Align CSP `connect-src` to `https://api.studentpg.in`, fix missing `application-prod.properties` / JDK version parity, and add `JWT_SECRET` to `docker-compose.yml`.

#### `BUG-039` — Homepage Mobile `320px` Hero Clips Student Image, Placeholder & `Filters` Pill
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/home/MarketplaceHero.tsx`
- **Evidence:** `home_320x667.png` shows the right-side hero student image clipped at the container edge, search input placeholder truncated (`"Search locality, area or landm"`), and `"Filters"` clipped to `"Filt"`.
- **Fix Plan:** Hide/stack hero image below `sm:`, enable `flex-wrap` / compact labels on quick-filter pills, and shorten placeholder on `320px`.

#### `BUG-040` — `/admin` Calls Owner-Only Notifications Endpoint (`403`) & Shows Hardcoded Bell Badge `5`
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED** *(NEW in authenticated Admin browser QA)*
- **Location:** `frontend/src/app/admin/page.tsx:13,34,39,66`
- **Evidence (`admin_logged_in_1440.png` + `phase2_auth_browser_report.json`):** Every `/admin` load fires `GET http://localhost:8080/api/notifications/unread-count`, which fails with HTTP **`403`** for `ROLE_ADMIN`. Line `39` (`const unreadCount = unreadNotifications?.count ?? 5;`) then renders a hardcoded red **`5`** badge on the admin bell icon.
- **Fix Plan:** Do not call owner-only `/api/notifications/unread-count` from `/admin` (or add a dedicated admin unread endpoint) and never fall back to `?? 5`.

---

### P3 — Polish, Dead Code & Trust Copy

#### `BUG-019` — Unused Dead Component `SupportContactCard` Contains Fake Submit Stub
- **Severity:** P3 | **Evidence:** `CODE` | **Status:** SUSPECTED *(runtime confirmed NOT rendered on `/support`)*
- **Location:** `frontend/src/features/support/components/SupportContactCard.tsx:6-12`
- **Evidence:** `support_after_submit.png` and repo-wide search confirmed `SupportContactCard` is never imported anywhere.
- **Fix Plan:** Include in founder-approved deletion candidates list.

#### `BUG-033` — `PGCard` Shows `1/0` Counter When Listing Has Zero Images
- **Severity:** P3 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/pg/PGCard.tsx:97-104`
- **Evidence (`student_search_1440.png` + `phase2_auth_browser_report.json`):** `QA Zero Image PG` (`images=[]`) visibly displays **`1/0`** badge (`hasZeroImageCounter1Of0: true`).
- **Fix Plan:** Hide counter button when `images.length === 0`.

#### `BUG-034` — `PGDetailsView` Hardcodes `"24x7 Security"` Always Available
- **Severity:** P3 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/pg/PGDetailsView.tsx:182-185`
- **Evidence (`phase2_auth_browser_report.json`):** On `QA Verified Sunrise Boys PG` with `powerBackup=false`, UI rendered **`24x7 Security`** (`has24x7Security: true`, `hasPowerBackupLabel: false`).
- **Fix Plan:** Render strictly persisted DB amenity flags.

#### `BUG-035` — Unverified Marketing Claims Rendered Across Public & Auth Pages
- **Severity:** P3 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/home/MarketplaceHero.tsx:100`, `frontend/src/app/(auth)/owner/login/page.tsx:73-74`, `frontend/src/app/(auth)/owner/register/page.tsx:66-67`, `frontend/src/app/(public)/about/page.tsx:25,31`, `frontend/src/app/page.tsx:17`
- **Evidence:** Screenshots confirmed `"Trusted by 50,000+ Students"` on `/` (`home_1440x900.png`, `home_320x667.png`) and `50K+ Happy Students`, `10K+ Verified PGs`, `100+ Areas Covered`, `24/7 Helpline Active` on `/owner/login` (`owner_login_1440.png`).
- **Fix Plan:** Replace with factual Bhopal v1 copy or real DB counts.

#### `BUG-036` — Browser `alert()` Used on Owner Dashboard Delete Failure
- **Severity:** P3 | **Evidence:** `CODE` | **Status:** SUSPECTED *(delete failure alert not triggered in QA script)*
- **Location:** `frontend/src/app/owner/dashboard/page.tsx:67,71`
- **Fix Plan:** Replace native `alert()` with inline dismissible error state.

#### `BUG-037` — Duplicate Unused Next.js Mail/Admin Proxy Routes & Stray Repo Artifacts
- **Severity:** P3 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting founder deletion approval)*
- **Location:** `docs/PROJECT_AUDIT.md` Section 6.
- **Fix Plan:** Delete approved items cleanly during Phase 4.

#### `BUG-038` — `backendClient` Overwrites Specific `401`/`403` JSON Messages
- **Severity:** P3 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/api/backendClient.ts:299-314`
- **Evidence (`phase2_runtime_api_report.json`):** Direct backend `401` returned `{"success":false,"status":401,"message":"Authentication required"}`, while Next.js proxy `401` overwrote it to `{"status":401,"message":"Your session has expired. Please log in again."}`.
- **Fix Plan:** Preserve sanitized backend error messages where safe.

---

## 5. Additional Minor Runtime Observations

1. **Owner login default redirect:** Both `qa-unverified@example.local` and `qa-verified@example.local` landed on `/owner/profile` instead of `/owner/dashboard` after login (`ownerUnverifiedLogin.url`, `ownerVerifiedDashboard.url`). Confirm desired post-login route during Phase 4.
2. **Backend `GET /api/student/pgs/{pendingId}` empty `200`:** Returning `200` with empty body for a `PENDING` PG should return `404` alongside `BUG-004`.
3. **Donut legend truncation:** Captured under `BUG-026` (`"Appro... 4 (80%)"` at `1440px` in `admin_logged_in_1440.png`).
4. **Forgot-password normalization:** `forgotPasswordUppercaseStatus: 200` returned `"Please wait before requesting another code."`, confirming case normalization works on that endpoint (unlike other `OwnerService` `findByEmail()` calls).

---

## 6. Remaining `Not Verified` Items

1. **Real Brevo SMTP/API & Cloudinary Staging Verification:** Deferred to isolated staging test (Phase 2 used local mock Brevo sink and dummy Cloudinary keys).
2. **`docker compose up` Container Stack (`BUG-032`):** Docker Desktop pipe unreachable on this workstation; portable MongoDB `7.0.50` used instead.
3. **`AdminLogoutButton` UI Click (`BUG-023`):** QA script did not open the header dropdown before clicking Logout (`adminLogoutFinalUrl` stayed `/admin`).
4. **Next.js Login Proxy Cookie Split (`BUG-017`):** Forms currently call backend directly; proxy `Set-Cookie.split(',')` path unexercised at runtime.
5. **Interactive Stress Cases:** Real file upload multipart flows (blocked by `BUG-015`/`016`), 3G throttling, and double-click form submit on API-connected forms.

---

## 7. Batch 1 Deferred Remediation Backlog (Recorded at Closure)

The following items were explicitly deferred during final Batch 1 (`fix/p0-media-kyc-safety`) closure and remain open for their assigned batches/gates:

1. **R-05 — Client-side `expectedVersion` for destructive and moderation actions (Batch 3):** Owner/admin `deletePG`, `uploadImages`, `deleteImage`, `replaceImage`, `setPublished`, `setFeatured`, `approvePG`, and `rejectPG` rely on server-side `@Version` during execution only and do not yet accept client-supplied `expectedVersion` to reject stale-tab actions.
2. **R-06 — Production MongoDB unique indexes (Mandatory Batch 5 prerequisite):** Under `MONGO_AUTO_INDEX=false`, run a read-only duplicate/mixed-array audit and manually create both `unassigned_image_uploads.publicId` (unique) and `pg_images_public_id_unique_idx` (partial unique multikey on `pgs.images.publicId`) on MongoDB Atlas before production deployment.
3. **Multi-image claim reconciliation and residual cleanup risks:** Multi-image claiming (`addPG` / `updatePG`) executes per-image atomic deletes without multi-document transactions; ambiguous write timeouts and `deleteUnassignedImage` / `add-pg` `Promise.all` partial upload failures intentionally preserve assets as safe orphans pending a reconciliation cleanup task. Reference-check-to-Cloudinary-delete remains two separate operations (mitigated by removing DB references first).
4. **Maximum six featured listings concurrency race (Batch 3):** `AdminService.setFeatured` (`countByIsFeaturedTrue() >= 6` followed by `save()`) is not atomic across concurrent admin requests and can exceed 6 featured listings under race conditions.
5. **Cloudinary SDK timeouts and deletion-result handling (`R-10`):** `cloudinary.uploader().upload` / `destroy` calls lack custom SDK HTTP timeouts (unlike the 5s/10s bounded `RestTemplate` download client), and `CloudinaryService.deleteImage` does not enforce/return the remote destroy result status.
6. **KYC response content-type validation and error semantics (`R-11`):** `OwnerVerificationAdminController.getDocument` parses `document.contentType()` without an explicit allowlist, makes `?documentRef=` optional for direct callers, and `AdminService.getVerificationDocument` maps storage retrieval failures to `IllegalStateException` (HTTP `400`) instead of `502`/`503`.
7. **Production SMTP and Cloudinary staging verification:** Validate real Brevo SMTP STARTTLS handshake under the standard JVM CA truststore (with `mail.smtp.ssl.trust` removed) and real authenticated Cloudinary KYC upload/download/destroy lifecycle in an isolated staging environment prior to production release.

---

## 8. Batch 2 Residual Risks & Deployment Prerequisites (OTP & Authentication Hardening)

The following items were documented during the Batch 2 (`fix/p0-otp-hardening`) corrective security review. Production deployment remains **NO-GO** until all mandatory prerequisites and subsequent remediation batches are complete:

1. **`OTP_HMAC_SECRET` deployment prerequisite & rotation impact (Mandatory before deploy):**
   - Configure a dedicated, randomly generated `OTP_HMAC_SECRET` (>= 32 bytes, distinct from `JWT_SECRET`) on Render and any Docker/staging host. Application startup fails closed when missing, short, placeholder/repeated, or equal to `JWT_SECRET`.
   - Rotating `OTP_HMAC_SECRET` immediately invalidates all in-flight `v2:` OTP challenges and changes keyed `otp_rate_limits._id` identifiers (resetting active OTP rate-limit buckets until the new window populates). Perform rotation only during low-traffic windows and inform ops that pending OTPs (10-minute lifetime) must be re-requested.
2. **Database indexes under `MONGO_AUTO_INDEX=false` (Mandatory Batch 5 prerequisite):**
   - Verify and manually create the unique index on `owners.email` (`db.owners.createIndex({ email: 1 }, { unique: true, name: "email_unique_idx" })`) and `admins.email` on MongoDB Atlas after a read-only duplicate audit.
   - Optionally create the TTL cleanup index on `otp_rate_limits` (`db.otp_rate_limits.createIndex({ expiresAt: 1 }, { expireAfterSeconds: 0, name: "otp_rate_limits_ttl_idx" })`) so expired rolling-hour rate-limit documents are purged automatically.
3. **Legacy 64-hex SHA-256 OTP migration fallback (Post-deploy cleanup):**
   - `OtpCryptoService` temporarily accepts pre-Batch-2 64-hex unsalted SHA-256 OTP hashes for `REGISTRATION` and `PASSWORD_RESET` only (strictly rejected for `EMAIL_CHANGE`), while still enforcing expiry, 5-attempt cap, and atomic single-use consumption. Remove this fallback once the 10-minute pre-deploy OTP window has elapsed.
4. **Account enumeration side channels (Mail outage fixed; residual timing only):**
   - `registerOwner`, `resendRegistrationOtp`, and `forgotPassword` now return uniform generic `201`/`200` responses even on mail-delivery failures while preserving quota consumption, clean retries after cooldown, and not inserting new owners on failed initial delivery.
   - Residual note: synchronous email delivery creates a measurable timing delta between existing/rate-limited and new/eligible public requests. No artificial sleeps or unapproved async email queue were added; revisit async dispatch in Batch 5/post-MVP if required.
5. **Pre-registration account takeover — RESOLVED via `pending_registrations` (Option 1):**
   - **Schema change (Approved):** Added `pending_registrations` collection (`_id`: random 128-bit hex `challengeId`, `email` normalized lowercase, `name`, `phone`, `whatsappNumber`, `passwordHash` BCrypt, `otpHash` v2 HMAC bound to `REGISTRATION + challengeId + email + otp`, `otpExpiry`, `otpAttempts`, `createdAt`, `expiresAt`). New unverified signups are NEVER inserted into `owners`.
   - **API contract changes (Approved):**
     - `POST /api/owners/register` always returns `RegistrationResponse` (`{ success, message, challengeId }`, `HTTP 201`, random 32-hex `challengeId` even when email is ineligible/rate-limited/mail-failed for anti-enumeration, `Cache-Control: no-store`).
     - `POST /api/owners/verify-registration` now requires `{ email, challengeId, otp, password }`, validates explicit `otpExpiry` AND `expiresAt` (never relying solely on TTL cleanup), verifies v2 HMAC OTP and BCrypt password, consumes the exact challenge and inserts the verified `Owner` inside a **MongoDB replica-set transaction** (`MongoTransactionManager` with `TransientTransactionError` retry and fail-closed `UnknownTransactionCommitResult` handling), removes competing pending records for that email, and mints a session cookie strictly for the newly created `Owner`.
     - `POST /api/owners/resend-registration-otp` now requires `{ email, challengeId }`, targets only that exact `pending_registrations` record without changing credentials, and enforces the identity-wide `otp_rate_limits` quota (60s cooldown, 5/rolling hour).
     - Frontend `OwnerRegisterForm` stores ONLY `email` + opaque `challengeId` in `sessionStorage` (never plaintext password).
   - **Legacy unverified `Owner` records (Safe policy — no blind mutation):**
     - Legacy email+OTP verification, repeated registration, and resend endpoints NEVER overwrite, delete, or activate legacy unverified, suspended/disabled, or existing verified `Owner` records.
     - `resetPassword` replaces password and clears `registrationOtp*`/`pendingEmail`/`emailChangeOtp*`/`resetOtp*` without flipping `emailVerified=false` or `active=false`.
     - **Production reconciliation prerequisite (Requires explicit founder approval before execution):** Run a read-only Atlas audit (`db.owners.find({ emailVerified: false }, { _id: 1, email: 1, active: 1, verificationStatus: 1, registrationOtpExpiry: 1 })`) to inventory any pre-Option-1 unverified rows. Do not bulk-delete or auto-activate them; recover legitimate owners only via fresh email-ownership proof + user-selected password and explicit profile review.
   - **Mandatory MongoDB Atlas / Production Prerequisites (`MONGO_AUTO_INDEX=false`):**
     - Replica set enabled (Atlas M0/M10+ supports transactions) and collections `owners`, `admins`, and `pending_registrations` pre-created before serving registration traffic.
     - Unique indexes: `owners.email` (`email_unique_idx`), `admins.email` (unique).
     - Supporting & cleanup indexes: `db.pending_registrations.createIndex({ email: 1 }, { name: "pending_reg_email_idx" })` and optional TTL index `db.pending_registrations.createIndex({ expiresAt: 1 }, { expireAfterSeconds: 0, name: "pending_reg_ttl_idx" })` (**TTL cleanup never replaces explicit expiry validation**).
6. **Non-atomic login lockout counter & log sanitization status:**
   - `AuthService.login` no longer executes full-document `save(owner)` / `save(admin)` calls and guards lock-state updates + JWT issuance with `password`, `active`, `emailVerified`, and `tokenVersion` checks (rejecting stale logins without minting JWTs). However, concurrent login `failedLoginAttempts` increments remain non-atomic because login lockout redesign was explicitly excluded from Batch 2 scope.
   - `EmailService`, `OwnerService`, `AuthService`, `OtpRateLimitService`, `AdminSeeder`, and `JwtAuthenticationFilter` are now sanitized to emit no plaintext emails, raw JWTs, credentials, OTPs, provider bodies, or secrets.
7. **Other `save()` hygiene outside Batch 2 scope:**
   - `AdminSeeder.java` uses `adminRepository.save(admin)` once during bootstrap when no admin record exists. PG-related writes, CSRF protection, trusted-proxy configuration, and `BigDecimal` rent filtering remain tracked for Batches 3–5.
8. **Registration Transaction Contention & Retry Reliability (Option A Corrective Fix — RESOLVED):**
   - **Root cause (reproduced `0/10` on `concurrentVerificationAndCompetingChallengesCreateExactlyOneOwner`):** `OwnerService.executeAtomicRegistrationTransaction` previously used `MAX_TX_TRANSIENT_RETRIES = 2` (3 attempts max) with zero backoff/jitter, causing 10-way simultaneous verification bursts on the same `PendingRegistration` document to exhaust retries (`84 DataIntegrityViolationException`, `15 UncategorizedMongoDbException`, `1 TransactionSystemException` across 100 threads) and throw uncontrolled `IllegalStateException` (`500`). The old test's `finally { pool.shutdownNow(); }` also interrupted the winning transaction mid-commit, stalling subsequent runs for `~72–84s` (`transactionLifetimeLimitSeconds`). No duplicate owners, partial accounts, bad OTP consumption, unauthorized activation, or pre-commit cookies occurred even during failures.
   - **Retry policy implemented (`OwnerService.java` + `ServiceUnavailableException` + `GlobalExceptionHandler` HTTP `503`):**
     - `MAX_TX_TRANSIENT_RETRIES = 8` (up to `9` attempts, justified for ~10-way concurrent challenge bursts).
     - Exponential backoff with equal jitter (`15ms` base, `250ms` cap) and `MAX_TX_RETRY_DURATION_MS = 2000L` total wall-clock retry budget (`System.nanoTime()`).
     - Each retry starts a fresh MongoDB transaction and re-queries DB state from scratch; `hasMongoErrorLabel` guards against cyclic cause chains.
     - `UnknownTransactionCommitResult` is checked **first**, fails closed immediately with zero retries, never issues a session cookie, and returns sanitized HTTP `503` (`Cache-Control: no-store`).
     - Exhausted infrastructure retries and thread interruption (interrupt flag restored) return sanitized HTTP `503` (`Cache-Control: no-store`, no `Set-Cookie`).
     - Permanent conflicts (`RegistrationAbortException`, `DuplicateKeyException`, consumed challenges) terminate on attempt 1 with controlled generic HTTP `400` (`GENERIC_VERIFY_REG_FAIL_MESSAGE`, no `Set-Cookie`, anti-enumeration preserved).
   - **Verification:** `OwnerRegistrationTransactionRetryTest` deterministic fault-injection suite (`8/8` tests) passed; `Batch2OtpMongoAtomicityIntegrationTest#concurrentVerificationAndCompetingChallengesCreateExactlyOneOwner` (refactored with graceful `shutdown()` + `awaitTermination(30s)` worker collection and stricter owner/pending assertions) passed **`10/10` consecutive runs (`20.8s–25.6s`, zero lock stalls)**; isolated live HTTP 10-way burst QA returned **`{"200":1,"400":9}`** (`cookiesOnSuccess=1`, `cookiesOnNonSuccess=0`, `fiveHundreds=0`, `owners=1`, `pending=0`); `/owner/register` UI loaded cleanly (`consoleErrors=0`, `pageErrors=0`); full regression passed **`201/201` backend**, **`39/39` Vitest**, and **`62/62` Next.js build**.
   - **Remaining note:** Production `owners.email` / `admins.email` unique indexes and replica-set availability remain mandatory release prerequisites; legacy unverified `Owner` audit, legacy 64-hex OTP removal, non-atomic login lockout counter, CSRF, and trusted-proxy/cookie config remain open for Batches 4–5.

---

## 9. Batch 3 Remediation Status, Residual Lifecycle Gaps & Deployment Prerequisites

The following items were implemented or documented during **Batch 3 (`fix/p0-functional-ui`, baseline `86d8feeceba673f46de4ce805940423ba4b1cefc`)**. Production deployment remains **NO-GO** until Batches 4–5 and all deployment prerequisites are completed:

1. **Completed in Batch 3:**
   - **B3-01 (`PGImage` equality & location order):** Added exact `(publicId, url)` `equals`/`hashCode` to `PGImage` (order-sensitive, no trim/normalization). Moved `normalizeAndValidateLocation` before `hasPGChanged` and compared against server-validated trusted image entries.
   - **B3-02 (`BigDecimal` comparison):** Replaced scale-sensitive `Objects.equals` on `rent` and `securityDeposit` with `BigDecimal.compareTo`, preserved `RoomPriceEntry` numeric equality, and made `roomPricing` list comparison order-insensitive without discarding duplicates or mutating stored ordering. No `Decimal128` migration performed.
   - **B3-03 (`/filter` locality search):** Kept `city=Bhopal`, moved locality chips and debounced custom locality typing to `q`, forwarded `q` through `/api/public/pgs` to `/api/search` (aligned with `/search`), added chip deselection, Clear All, URL restoration, and stale-response cancellation (`AbortController` + request sequence guard).
   - **B3-04 (Mobile Apply button overlap):** Option A — kept `BottomNav` visible and anchored `/filter`'s sticky Apply bar at `bottom-[calc(61px+env(safe-area-inset-bottom))] md:bottom-0 z-40` with non-duplicated safe-area padding and `pb-[calc(148px+env(safe-area-inset-bottom))] md:pb-28` on `<main>`.
   - **B3-05 (`expectedVersion` concurrency contract):** Enforced mandatory client-supplied `expectedVersion` (non-negative integer or explicit `"legacy"` sentinel for DB `version == null`) across owner/admin `deletePG`, `uploadImages`, `deleteImage`, `replaceImage`, `setPublished`, `setFeatured`, `approvePG`, `rejectPG`, and owner/admin `updatePG`. Added typed admin DTOs (`ApprovePGRequest`, `PublishPGRequest`, `FeaturedPGRequest`, updated `RejectPGRequest`), `AdminDashboardOverviewResponse.PendingPGItem.version`, missing `PUT /api/owner/pgs/[id]/images` Next.js proxy, and `HttpMessageNotReadableException` -> HTTP `400` handler. Omitted versions always return `409 ConflictException`; malformed/negative versions return `400`. Ownership/auth checks run before version conflict disclosure, and version checks run before Cloudinary side effects.
   - **B3-06 (Atomic max-6 featured capacity — Option B):** Added `FeaturedPgLockService` using singleton lock document `{ _id: "FEATURED_PG_CAP", rev: <long> }` inside `featured_pg_slots` (`upsert(false)`, fails closed if missing or transaction infra unavailable) under `MongoTransactionManager` + `TransactionTemplate` with bounded `TransientTransactionError` retry and fail-closed `UnknownTransactionCommitResult` handling. Enforced eligibility (`APPROVED && published && active VERIFIED owner`), idempotent re-feature, atomic clearing of `isFeatured`/`featuredUntil` on `rejectPG`, `setPublished(false)`, and material owner `updatePG` resetting to `PENDING`, non-auto-re-feature on reapproval/republication, and external Cloudinary cleanup strictly after transaction commit.
2. **Mandatory Production Initialization Prerequisite (`featured_pg_slots` — do NOT auto-upsert):**
   - Run a **read-only Atlas audit first**:
     - `db.pgs.countDocuments({ isFeatured: true })`
     - `db.pgs.find({ isFeatured: true }, { _id: 1, approvalStatus: 1, published: 1, ownerId: 1 })`
   - If more than 6 featured PGs or ineligible featured PGs exist, resolve them explicitly with founder approval before initializing; **never** silently clear production data.
   - After confirming replica set is active and collections (`pgs`, `owners`, `featured_pg_slots`) exist, initialize the singleton lock document once:
     - `db.createCollection("featured_pg_slots")`
     - `db.featured_pg_slots.insertOne({ _id: "FEATURED_PG_CAP", rev: NumberLong(0) })`
3. **Completed in Batch 3 Part C (Corrective Implementation & Browser UI QA):**
   - **C1 (Image moderation lifecycle — RESOLVED):** `PGService.uploadImages`, `deleteImage`, and `replaceImage` now enforce authorization, `expectedVersion`, `featuredPgLockService != null`, and input validation before external Cloudinary calls; run Cloudinary uploads/deletes strictly outside retryable transactions; apply `applyImageModerationTransition` inside `FeaturedPgLockService.executeInFeaturedTransaction(...)` (any material change on an `APPROVED` listing resets `approvalStatus` to `PENDING` and atomically clears `isFeatured`/`featuredUntil`, preserving `PENDING`/`REJECTED` and genuine no-ops); delete old Cloudinary assets strictly after commit; and never restore claims or delete potentially referenced assets after an ambiguous commit.
   - **C2 (Existing location preservation & strict GeoJSON parsing — RESOLVED):** Added runtime-only `@Transient @JsonIgnore` tracking fields on `PG` (zero persisted schema changes) and `PGService.resolveValidatedLocation(PG incoming, GeoJsonPoint existingLocation)` across owner `updatePG` and admin `createPG`/`updatePG`. Omitted location fields preserve stored GeoJSON; explicit `null` location or both `null` coordinates remove it; incomplete/invalid coordinates or contradictory `location` vs `(latitude, longitude)` return HTTP `400`; and `-0.0` normalizes to `0.0`. During Part C QA, added `PG.StrictGeoJsonPointDeserializer` so malformed GeoJSON objects (e.g., `{x, y}` without `type: "Point"` and `coordinates`) fail with HTTP `400` instead of silently deserializing to `null` and clearing stored locations (while preserving RFC 7946 `Point`, echoed `{x, y, type, coordinates}`, omitted fields, and explicit `null`).
   - **Edit PG UI no-op `roomType` fix (Caught by Part C Browser UI QA — RESOLVED):** `frontend/src/app/owner/edit-pg/[id]/page.tsx` previously rewrote `roomType` to `roomPricing[0].roomType` on save, causing unchanged listings with `roomType: 'DOUBLE'` and `roomPricing: [SINGLE, DOUBLE]` to reset `APPROVED -> PENDING` and clear `isFeatured`. Updated payload mapping to preserve `form.roomType` whenever it remains present in `roomPricing` (with regression assertion in `editPgWizardRegression.test.tsx`).
   - **C3 (Concurrency & API review — CONFIRMED):** Verified `PGVersionToken` (missing/blank -> `409`, malformed/negative/`BigInteger` overflow -> `400`, conflicting query+body -> `400`, explicit `"legacy"` sentinel for DB `version == null`), auth-before-version checks, no silent snapshot version substitution or auto-retry on the frontend, and singleton-lock-first ordering across every featured-membership writer.
   - **C4 (Verification notes):** Backend Maven suite passed **`193/193`** (`0` failures, `0` errors, `0` skipped) in Part C. Frontend passed `eslint`, `tsc --noEmit`, **`39/39`** Vitest tests (`11` files), and `next build` (`62/62` routes). Isolated Part C QA passed **`15/15`** checks (`13/13` real Edge browser UI checks including 2-tab Admin `409`, Owner no-op/price-edit/stale-delete, and `320px`/`375px`/`390px` `/filter` checks + `2/2` labeled API checks; `consoleErrors=0`, `pageErrors=0`). Cloudinary remains mocked in local tests and was not verified against live Cloudinary.
   - **Minor non-blocking observation:** `PGService.updatePG` still calls `mt.save(current)` on no-op owner edits, incrementing `@Version` even though `approvalStatus`, `isFeatured`, `roomType`, and stored fields stay unchanged.
4. **Deferred / Remaining Items (Require Separate Batches or Founder Approval):**
   - **Owner deactivation / un-verification lifecycle:** No backend endpoint currently sets `owner.active = false` or downgrades `verificationStatus` from `VERIFIED` (`OwnerService.submitVerification` rejects `VERIFIED` owners and `AdminService.rejectOwnerVerification` accepts `PENDING` only). Public visibility double gate still blocks any ineligible owner's PG from appearing publicly, but if an admin deactivation/un-verification flow or manual DB edit is added later, it must also clear `isFeatured`/`featuredUntil` inside `FeaturedPgLockService`.
   - **Pre-existing `BigDecimal` String storage vs `minRent`/`maxRent` Double range queries:** Confirmed during Batch 3 real MongoDB testing that `SearchService` / `StudentService` numeric `lte`/`gte` comparisons (`Double`) do not match BSON String-encoded `BigDecimal` `rent` values (`"5000"`). `Decimal128` migration remains tracked for Batches 4–5.
   - **Batch 1 & Batch 2 blockers preserved:** `R-06` unique indexes, `R-10` Cloudinary SDK timeouts, `R-11` KYC content-type allowlist, `OTP_HMAC_SECRET`, `owners.email`/`admins.email` unique indexes, `pending_registrations` indexes, legacy unverified `Owner` audit, legacy 64-hex OTP removal, non-atomic login lockout counter, CSRF, and trusted-proxy/cookie configuration remain open for Batches 4–5.

---

## 10. Batch 4 Remediation Status (Option B Same-Origin Proxy, Trusted IP, CSRF & Host-Only Cookies)

Implemented on branch `fix/p0-proxy-csrf-cookies` (baseline `42dd433c6f8007b64fa0ccb555e5434ac2ac0ce4`). Production deployment remains **NO-GO** until Batch 5 (production indexes, `Decimal128` rent migration, legacy account/OTP cleanup) and isolated staging verification are complete.

1. **Completed in Batch 4:**
   - **Option B Same-Origin Proxy Coverage:** Added missing explicit allowlisted Next.js API routes (`auth/csrf`, `auth/login`, `auth/logout`, `owners/register`, `owners/verify-registration`, `owners/resend-registration-otp`, `owners/profile`, `owners/profile-image`, `owners/verification`, `admin/pgs/pending`, `admin/pgs/suggestions`, `admin/owner-verifications`, `admin/owner-verifications/[ownerId]/document`, `admin/owner-verifications/[ownerId]/approve`, `admin/owner-verifications/[ownerId]/reject`, `public/captcha`, `contact`, `report-issue`, `student/pgs`, `student/pgs/[id]`, `student/pgs/search-suggestions`, `search`), added `PATCH` to `admin/pgs/[id]/reject`, added `DELETE` to `owner/profile-image`, switched `baseApi` to relative URLs (`baseUrl: ''`), fixed `ownerApi.updateAvatar` to send `FormData`, and migrated all browser callers (`OwnerVerificationQueue`, `contact`, `report-issue`, `AdminPGList`, `owner/add-pg`, `owner/dashboard`, `owner/settings`, `OwnerForgotPasswordForm`, `lib/cloudinary`) off direct backend URLs.
   - **P0-07 (Trusted Proxy & Zero-DNS Client IP):** Disabled `server.forward-headers-strategy=framework` (`none`), removed `server.tomcat.remoteip.*`, removed blind `X-Forwarded-For`/`X-Real-IP` relay in `backendClient.ts`, and introduced shared pure-Java zero-DNS `ClientIpResolver` (constant-time `X-Internal-Proxy-Secret` + single literal `X-Client-IP` for Vercel->Render; explicit non-wildcard CIDR right-to-left XFF for Docker/Nginx; strict fail-closed on malformed/hostname/multi-value headers). Normalized paths in `AuthRateLimitingFilter` (`;...`, `//`, `..`, trailing slash, lowercase) and added rate limits for `GET /api/public/captcha` and `PUT /api/owners/change-password`.
   - **P0-08 (Defense-in-Depth CSRF):** Added `CsrfTokenService` (`app.csrf.hmac-secret` >= 32 bytes distinct from `JWT_SECRET`/`OTP_HMAC_SECRET`, domain-separated subkey `"studentpg-csrf-v1"`, `2h` TTL, bound to `SHA-256(jwt)` or `"anon"`) and `CsrfProtectionFilter` across all `POST`/`PUT`/`PATCH`/`DELETE` with zero broad or Bearer exemptions (`Sec-Fetch-Site: same-origin`, exact `Origin` / strict `Referer` fallback, signed session-bound `csrf_token` cookie + `X-CSRF-Token`). Enforced matching checks in `frontend/src/lib/proxySecurity.ts` and shared `frontend/src/lib/csrfClient.ts`. Disabled CORS `allowCredentials` on backend (`false`).
   - **P0-09 (Host-Only Cookies & `no-store`):** Centralized cookie building/clearing in `AuthCookieHelper` (host-only with empty `COOKIE_DOMAIN`, `HttpOnly` on `access_token`, `SameSite=Lax`, `Path=/`, `Secure` in prod), rotated `csrf_token` on login/verify-registration, cleared both cookies on logout/verify-email-change/change-password, aligned `frontend/src/auth/cookies.ts` and `middleware.ts` cookie expiration attributes, forwarded multiple `Set-Cookie` headers verbatim via `headers.append`, and added `Cache-Control: no-store`, `Pragma: no-cache`, and `X-Content-Type-Options: nosniff` on sensitive auth/profile/admin/KYC/CAPTCHA responses.
   - **4 MB Upload Body Cap:** Aligned frontend (`CONFIG.MAX_IMAGE_SIZE_BYTES = 3_900_000`, `MAX_UPLOAD_REQUEST_BYTES = 4 MB`), Next.js streaming `readBoundedFormData` (upfront `Content-Length` + chunk-by-chunk cap + per-file/aggregate check returning `413` before buffering/forwarding), Spring Boot (`max-file-size=4MB`, `max-request-size=4MB`, `max-swallow-size=4MB`), `ImageValidator`, `OwnerService`, `PGService`, and `ContactController` (aggregate check before decoding/uploading).
   - **Config & Infrastructure Alignment:** Reconciled `.env.example`, `frontend/.env.example`, `docker-compose.yml`, `backend/nginx.conf` (routes `/api/*` through Next.js, strips spoofed `X-Internal-Proxy-Secret`/`X-Client-IP`/`Forwarded`, `client_max_body_size 4M`, `connect-src 'self'`), `backend/RENDER_DEPLOYMENT.md`, and `frontend/next.config.ts` (`output: "standalone"` for `frontend/Dockerfile` stage 3, `connect-src 'self'`).
2. **Remaining Staging / Production Prerequisites & Future Options:**
   - **Mandatory Secrets Setup:** Configure matching `JWT_SECRET` (>= 64B) and `INTERNAL_PROXY_SECRET` (>= 32B) on both Vercel and Render, plus distinct `OTP_HMAC_SECRET` (>= 32B) and `CSRF_HMAC_SECRET` (>= 32B) on Render before deployment.
   - **Staging Verification Required (Not verifiable locally):** Live `x-vercel-forwarded-for` -> `X-Client-IP` -> Render `ClientIpResolver` behavior, Render cold-start vs Vercel function timeout tolerance, legacy `.studentpg.in` cookie cleanup / one-time forced re-login on `studentpg.in`, direct `api.studentpg.in` rejection of cross-origin CSRF / CORS credentials, and live Brevo SMTP TLS + Cloudinary staging tests.
   - **Preview Deployments:** `*.vercel.app` preview URLs are intentionally excluded from `APP_ALLOWED_ORIGINS`/`CSRF_ALLOWED_ORIGINS` (no wildcard matching).
   - **Future Upload Option:** Signed direct-to-Cloudinary uploads can be evaluated post-MVP if files larger than `3.7 MB` / `4 MB` proxy body cap are required.
   - **Batch 1–3 blockers preserved:** `R-06` unique indexes, `R-10` Cloudinary timeouts, `R-11` KYC content-type allowlist, `owners.email`/`admins.email` unique indexes, `pending_registrations` indexes, `featured_pg_slots` singleton init, legacy unverified `Owner` audit, legacy 64-hex OTP removal, non-atomic login lockout counter, and `Decimal128` rent range storage remain open for Batch 5.
