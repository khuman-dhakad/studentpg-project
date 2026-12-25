# StudentPG Bhopal — Phase 2 Bug Register (`docs/BUGS.md`)

- **Date:** 2026-12-25
- **Branch:** `fix/production-audit-and-fixes`
- **Mode:** Audit & Runtime Verification Only — **no source code modified or fixed**
- **Privacy & Live Safety:**
  - Zero connection to MongoDB Atlas (live DB blocked by Phase 1 isolation guard).
  - Zero connection to user's personal Chrome profile. Browser QA ran in a brand-new temporary profile via installed Playwright Chromium (`C:\Users\hp\AppData\Local\ms-playwright\chromium-1255\chrome-win64\chrome.exe`, `--user-data-dir=<scratch>/qa-isolated-profile-*`, deleted automatically after exit).
  - Zero real emails sent and zero production Cloudinary uploads performed.

---

## 1. Classification Rule (Strict)

Per founder instruction:
- **`RUNTIME` | `CONFIRMED`:** Actually reproduced by executing the app, build, CLI audit, Node `jose` repro, Spring Boot boot probe, or isolated Chromium browser. (**8 bugs**)
- **`CODE` | `SUSPECTED`:** Identified from reading source code / git history / env key names, awaiting full local-MongoDB runtime reproduction once Docker Desktop pipe is reachable. (**31 bugs**)
- **`Not Verified`:** Runtime flows blocked by Docker MongoDB being unreachable (`127.0.0.1:27017` closed) or external mock/staging verification pending.

---

## 2. Phase 2 Execution Summary

| Check | Command / Runtime Probe | Exit / Status | Exact Observed Result |
| :--- | :--- | :---: | :--- |
| **Backend Tests (`.\mvnw.cmd test`)** | Unmodified shell (`MONGO_URI` unset, `backend/.env` present) | `1` | **88 tests run: 85 passed, 0 failures, 3 errors, 0 skipped.** All 3 errors occurred in `ContactControllerAtomicityTest.setup:47` (`Connection refused: getsockopt` on `127.0.0.1:27017`). `TestMongoSafetyGuardTest` passed (`2/2`), confirming `.env.test.nonexistent` was loaded instead of `backend/.env`. |
| **Docker / MongoDB Probe** | `docker ps`, `\\.\pipe\*`, `tasklist`, `netstat -ano` | **UNREACHABLE** | `open //./pipe/dockerDesktopLinuxEngine: The system cannot find the file specified.`; zero `docker`/`mongo` named pipes; zero `Docker*`/`com.docker*`/`mongod*` processes; no listener on port `27017`. **88/88 could NOT be confirmed.** |
| **Frontend Lint / TSC / Test** | `npm run lint`, `npx tsc --noEmit`, `npm test` | `0` | Lint `0`, TSC `0`, Vitest `6/6` files (`36/36` tests passed). |
| **Frontend Build** | `npm run build` | `0` | **49/49 routes generated.** **No `ƒ Middleware` bundle emitted.** |
| **Frontend Audit** | `npm audit --omit=dev` | `1` | **4 vulnerabilities (2 moderate, 2 high):** `postcss <=8.5.22` (high, nested in `next`), `semver 7.0.0 - 7.8.5` (moderate), `zod <4.6.6` (high). |
| **SSR Route-Guard Probe** | `http://127.0.0.1:3000` (unauthenticated, redirects disabled) | `0` | `/`, `/admin`, `/owner/dashboard`, `/owner/add-pg`, `/api/auth/session`, `/support`, `/search?saved=true`, `/auth/login` all returned **`HTTP 200`** (no server-side redirect). |
| **JWT Mismatch Repro (`jose`)** | `SignJWT` (`HS512`, 64-byte secret) -> `jwtVerify` (`['HS256']` vs `['HS512']`) | `0` | `HS256_VERIFY=REJECTED ERR_JOSE_ALG_NOT_ALLOWED`; `HS512_VERIFY=ACCEPTED`. |
| **Isolated Chromium QA** | `chromium-1255` headless, clean temp `--user-data-dir`, `12` pages x `4` viewports (`320x667`, `390x844`, `768x1024`, `1440x900`) | `0` | Zero horizontal document scrolling (`scrollWidth === innerWidth`) across all 48 checks; however **`320px` homepage visually clips hero photo, search placeholder, and `Filters` pill** (`home_320x667.png`). Unauthenticated `/admin` client-redirected to `/admin/login` after `GET http://localhost:8080/api/auth/session` failed; `/owner/dashboard` mounted & fired failing listing fetch (`Failed to load owner listings`) before client-redirecting to `/owner/login`. `/search?saved=true` ignored `saved=true`. `/search?q=<script>alert(1)</script>` triggered zero alerts/errors. `/owner/login` empty submit validated cleanly (`Email is required`, `Password must be at least 8 characters long`). `/support` does NOT render `SupportContactCard` (`support_after_submit.png`). |

---

## 3. Bug Register Summary Table

| ID | Sev | Evidence | Status | Title |
| :--- | :---: | :---: | :---: | :--- |
| `BUG-001` | P0 | `RUNTIME` | **CONFIRMED** | Next.js Edge middleware misplaced (`frontend/middleware.ts`) — SSR returns `200`, dashboard fires fetch before client redirect |
| `BUG-002` | P0 | `RUNTIME` | **CONFIRMED** | JWT algorithm mismatch (`HS256` in `jose` rejects `HS512` token with `ERR_JOSE_ALG_NOT_ALLOWED`) |
| `BUG-003` | P0 | `CODE` | SUSPECTED | Missing `JWT_SECRET` in `frontend/.env` and `docker-compose.yml` |
| `BUG-004` | P0 | `CODE` | SUSPECTED | Backend public queries omit Owner `verificationStatus == VERIFIED && active == true` double gate |
| `BUG-005` | P0 | `CODE` | SUSPECTED | Pre-KYC PG submission blocked in `PGService.addPG` and `add-pg/page.tsx` |
| `BUG-006` | P0 | `RUNTIME` | **CONFIRMED** | Backend boot crash (`PlaceholderResolutionException`) when `CAPTCHA_SECRET` is missing from `backend/.env` |
| `BUG-007` | P0 | `CODE` | SUSPECTED | Historical secrets committed in git history (`MONGO_URI`, `CAPTCHA_SECRET` fallback) |
| `BUG-008` | P0 | `CODE` | SUSPECTED | Fake synthetic room-type pricing (`1.25x` / `0.82x` multipliers) |
| `BUG-009` | P1 | `CODE` | SUSPECTED | Auth rate-limit bypass via left-most `X-Forwarded-For` parsing & broad RFC1918 proxy trust |
| `BUG-010` | P1 | `CODE` | SUSPECTED | `AdminService` missing `@CacheEvict` on owner KYC approve / reject |
| `BUG-011` | P1 | `CODE` | SUSPECTED | Admin PG table always empty (`Page<PG>` vs `PG[]` mismatch) |
| `BUG-012` | P1 | `CODE` | SUSPECTED | `PGService` returns validation/auth errors inside HTTP `201` / `200` `MessageResponse(true, ...)` |
| `BUG-013` | P1 | `CODE` | SUSPECTED | `OwnerService` case-sensitive `findByEmail()` & unsafe email change without revocation |
| `BUG-014` | P1 | `CODE` | SUSPECTED | `/owner/settings` profile update omits required `email` & `whatsappNumber` |
| `BUG-015` | P1 | `CODE` | SUSPECTED | `POST /api/owner/profile-image` sends JSON to multipart Spring endpoint (`415`) |
| `BUG-016` | P1 | `CODE` | SUSPECTED | `POST /api/owner/pgs/[id]/images` JSON->multipart mismatch + double-nested `MessageResponse` |
| `BUG-017` | P1 | `CODE` | SUSPECTED | Login proxy routes split `Set-Cookie` on `,`, emit duplicate cookies, and are bypassed by forms |
| `BUG-018` | P1 | `CODE` | SUSPECTED | Orphaned Cloudinary images on PG delete |
| `BUG-019` | P3 | `CODE` | SUSPECTED | Unused dead component `SupportContactCard` contains fake local submit stub *(not rendered on `/support` — runtime corrected)* |
| `BUG-020` | P1 | `CODE` | SUSPECTED | Hardcoded fake KPIs (`12%`/`8%`/`15%`/`5 new today`) & fallbacks (`?? 12`, `?? 5`, `?? 1243`) in Admin Dashboard |
| `BUG-021` | P1 | `CODE` | SUSPECTED | Search keyword drops structured filters & hardcodes `sortBy=rent` |
| `BUG-022` | P2 | `RUNTIME` | **CONFIRMED** | Blocking synchronous TTL `createIndex` calls in `ContactController.@PostConstruct` (~66s hang when DB unreachable) |
| `BUG-023` | P2 | `CODE` | SUSPECTED | `AdminLogoutButton` redirects admins to `/owner/login` |
| `BUG-024` | P2 | `CODE` | SUSPECTED | Multi-step PG wizards skip validation & `edit-pg` defaults `roomType` to `'Single Sharing'` |
| `BUG-025` | P2 | `CODE` | SUSPECTED | `OwnerHeader` shows `"Pending Verification"` for `NOT_VERIFIED` & `REJECTED` |
| `BUG-026` | P2 | `CODE` | SUSPECTED | `AdminDashboardView` invalid `lg:col-span-7.5`/`4.5`, dead time-range dropdown, 404 preview link, missing Reject |
| `BUG-027` | P2 | `CODE` | SUSPECTED | N+1 `ownerRepository.findById` query & `pgRepository.findAll()` scan in `AdminService.getDashboardOverview()` |
| `BUG-028` | P2 | `CODE` | SUSPECTED | Missing `DELETE /api/notifications/[id]` proxy & error swallowing (`500`) on `PATCH .../read` |
| `BUG-029` | P2 | `RUNTIME` | **CONFIRMED** | Saved / Wishlist incomplete (`/search?saved=true` ignored at runtime; heart state ephemeral in code) |
| `BUG-030` | P2 | `CODE` | SUSPECTED | Five Admin sidebar tabs (`Students`, `Reports`, `Enquiries`, `Users`, `Settings`) are static placeholders |
| `BUG-031` | P2 | `RUNTIME` | **CONFIRMED** | Production dependency advisories from `npm audit --omit=dev` (2 moderate, 2 high) |
| `BUG-032` | P2 | `CODE` | SUSPECTED | Deployment config mismatches (`nginx.conf`, `Dockerfile`, `docker-compose.yml`) |
| `BUG-033` | P3 | `CODE` | SUSPECTED | `PGCard` shows `1/0` counter & opens empty gallery when listing has 0 images |
| `BUG-034` | P3 | `CODE` | SUSPECTED | `PGDetailsView` hardcodes `"24x7 Security"` always available (`listing.powerBackup \|\| true`) |
| `BUG-035` | P3 | `RUNTIME` | **CONFIRMED** | Unverified marketing claims rendered live on `/` (`50,000+`), `/owner/login` (`50K+`, `10K+`, `100+`, `24/7`), plus code hits in `/owner/register`, `/about`, `app/page.tsx` metadata |
| `BUG-036` | P3 | `CODE` | SUSPECTED | Browser `alert()` used on owner dashboard delete failure |
| `BUG-037` | P3 | `CODE` | SUSPECTED | Duplicate unused Next.js mail/admin proxy routes & stray artifacts (`PROJECT_AUDIT.md` Section 6) |
| `BUG-038` | P3 | `CODE` | SUSPECTED | `backendClient` overwrites backend `401`/`403` JSON error messages with generic strings |
| `BUG-039` | P2 | `RUNTIME` | **CONFIRMED** | Homepage `320px` mobile hero visually clips student photo, search placeholder, and `Filters` pill (`home_320x667.png`) |

---

## 4. Detailed Findings (`BUG-001` – `BUG-039`)

### P0 — Production & Security Blockers

#### `BUG-001` — Next.js Edge Middleware Misplaced & Ignored (`middleware.ts` Outside `src/`)
- **Severity:** P0 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/middleware.ts:1-92`
- **Steps to Reproduce:**
  1. Run `npm run build` in `frontend/` -> route summary omits `ƒ Middleware`.
  2. Probe `GET http://127.0.0.1:3000/admin`, `/owner/dashboard`, `/owner/add-pg` without cookies (`MaximumRedirection 0`).
  3. Open `/admin`, `/owner/dashboard`, `/owner/add-pg` in isolated Chromium (`chromium-1255`).
- **Root Cause & Evidence:** App Router resides under `frontend/src/app/`, so Next.js ignores `frontend/middleware.ts`. Server returned `HTTP 200` for `/admin` (`11615` B), `/owner/dashboard` (`27415` B), and `/owner/add-pg` (`19542` B). Client-side JS guards eventually redirected to `/admin/login` and `/owner/login`, **but** `/owner/dashboard` mounted and logged `Failed to load owner listings: Error: Failed to fetch listings` before redirecting, and `/admin` fired `GET http://localhost:8080/api/auth/session` (also proving `NEXT_PUBLIC_API_URL` is build-baked to `http://localhost:8080`).
- **Fix Plan:** Move to `frontend/src/middleware.ts` together with `BUG-002` and `BUG-003`; confirm `ƒ Middleware` appears in `next build` and server emits `307`/`302` before SSR shell or dashboard mount.

#### `BUG-002` — JWT Signing Algorithm Mismatch (`HS256` Frontend vs `HS512` Backend)
- **Severity:** P0 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/auth/jwt.ts:47-53`, `backend/src/main/java/com/studentpg/security/jwt/JwtService.java:66,121-127`
- **Steps to Reproduce:** Execute Node `jose` runtime script signing a JWT with `HS512` and a 64-byte secret (matching JJWT `0.12.x` behavior in `JwtService.java:66,127`), then verify with `algorithms: ['HS256']`.
- **Root Cause & Evidence:** Runtime output: `HS256_VERIFY=REJECTED ERR_JOSE_ALG_NOT_ALLOWED "alg" (Algorithm) Header Parameter value not allowed` vs `HS512_VERIFY=ACCEPTED`.
- **Fix Plan:** Pin an explicit matching HS algorithm in both `JwtService.java` and `frontend/src/auth/jwt.ts` and add a cross-runtime regression test.

#### `BUG-003` — Missing `JWT_SECRET` in `frontend/.env` & `docker-compose.yml`
- **Severity:** P0 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting runtime verification once middleware runs)*
- **Location:** `frontend/src/auth/jwt.ts:13-23`, `frontend/.env` *(key names only)*, `docker-compose.yml:47-51`
- **Root Cause & Evidence:** `frontend/.env` contains legacy `COOKIE_SECRET` instead of `JWT_SECRET` (and lacks `BACKEND_INTERNAL_URL`, `NEXT_PUBLIC_APP_URL`). `docker-compose.yml:47-51` also omits `JWT_SECRET`. `jwt.ts:16-20` throws when missing.
- **Fix Plan:** Supply identical server-side `JWT_SECRET` (never `NEXT_PUBLIC_`) across Vercel, Render, local `frontend/.env`, and `docker-compose.yml`.

#### `BUG-004` — Backend Missing Public Visibility Double Gate (`APPROVED` AND Owner `VERIFIED` & `active`)
- **Severity:** P0 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting Docker MongoDB runtime repro)*
- **Location:** `backend/src/main/java/com/studentpg/modules/student/service/StudentService.java:61-66,82,158-174,189-193,214-218,233-237,263-264,328-331`, `backend/src/main/java/com/studentpg/modules/search/service/SearchService.java:50,56`
- **Root Cause & Evidence:** All public read/search/filter/nearby/suggestion/detail queries check only `approvalStatus == APPROVED`; none enforce `owner.verificationStatus == VERIFIED && owner.active == true`.
- **Fix Plan:** Enforce the double gate across every public query and detail lookup on the backend with regression tests.

#### `BUG-005` — Pre-KYC PG Submission Blocked (Contradicts Confirmed Founder Rule)
- **Severity:** P0 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting Docker MongoDB owner login runtime repro)*
- **Location:** `backend/src/main/java/com/studentpg/modules/pg/service/PGService.java:125-127`, `frontend/src/app/owner/add-pg/page.tsx:233-244`
- **Root Cause & Evidence:** Both backend (`IllegalStateException("Please verify yourself, then list your PG.")`) and UI block pre-KYC listing creation, contrary to the confirmed rule (allow `PENDING` submission pre-KYC; gate public visibility via `BUG-004`).
- **Fix Plan:** Allow pre-KYC `PENDING` PG submission with a clear informational banner and enforce visibility solely via backend double gate.

#### `BUG-006` — Backend Fails Boot When `CAPTCHA_SECRET` Is Missing in `backend/.env`
- **Severity:** P0 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/resources/application.properties:120`, `backend/src/main/java/com/studentpg/modules/app/controller/ContactController.java:61-62,79-81`, `backend/.env` *(key names only)*
- **Root Cause & Evidence:** Phase 0 Boot Probe 1 crashed on boot with `PlaceholderResolutionException: Could not resolve placeholder 'CAPTCHA_SECRET'`. Key-name audit confirms `CAPTCHA_SECRET` is still absent from local `backend/.env`.
- **Fix Plan:** Set a rotated random `CAPTCHA_SECRET` (>= 32 chars) in local `backend/.env`, Render, and Docker `.env`.

#### `BUG-007` — Historical Secrets Committed in Git History (`MONGO_URI` & `CAPTCHA_SECRET`)
- **Severity:** P0 | **Evidence:** `CODE` | **Status:** SUSPECTED *(git-history scan found literals; live credential validity intentionally untested)*
- **Location:** `backend/src/main/resources/application.properties` (commits `190f1b4`, `24f8ba2` Atlas `MONGO_URI`; `685958e`..pre-`b46f5bb` CAPTCHA fallback literal; removed in `bcb6a26`, `b46f5bb`). No secret values printed.
- **Fix Plan:** Rotate MongoDB Atlas DB credentials and `CAPTCHA_SECRET` before production launch.

#### `BUG-008` — Fake Synthetic Room-Type Prices (`1.25x` / `0.82x` Multipliers)
- **Severity:** P0 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live PG detail page runtime repro with Docker MongoDB)*
- **Location:** `frontend/src/components/pg/PGDetailsView.tsx:201-218`
- **Root Cause & Evidence:** Fabricates Single as `Math.round(baseRent * 1.25)` (`line 205`) and Triple as `Math.round(baseRent * 0.82)` (`line 215`).
- **Fix Plan:** Present DB schema **migration plan** for founder approval first; then persist and render genuine per-room prices only.

---

### P1 — Critical Functional & Security Bugs

#### `BUG-009` — Auth Rate-Limit Bypass via Left-Most `X-Forwarded-For` Spoofing & Broad RFC1918 Trust
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live backend runtime repro)*
- **Location:** `backend/src/main/java/com/studentpg/security/filter/AuthRateLimitingFilter.java:116-124,142-149`
- **Root Cause & Evidence:** Parses `xForwardedFor.split(",")[0].trim()` (attacker-controlled left-most hop) and trusts all `isSiteLocalAddress()` private IPs (`line 144`) instead of only configured trusted proxies.
- **Fix Plan:** Trust only configured proxy IPs/CIDRs and extract client IP right-to-left skipping trusted hops; add spoofed-header tests.

#### `BUG-010` — `AdminService` Missing `@CacheEvict` on Owner KYC Approve / Reject
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting Docker MongoDB runtime repro)*
- **Location:** `backend/src/main/java/com/studentpg/modules/admin/service/AdminService.java:140-165`
- **Root Cause & Evidence:** `approveOwnerVerification` (`line 140`) and `rejectOwnerVerification` (`line 152`) omit `@CacheEvict` on public Caffeine caches (`approvedPgs`, `pgDetails`, `searchSuggestions`, `pgSearch`), unlike `approvePG`/`rejectPG`/`deletePG`.
- **Fix Plan:** Add `@CacheEvict(..., allEntries = true)` to both KYC review methods + regression test.

#### `BUG-011` — Admin PG Listings & Approvals Table Always Empty (`Page<PG>` vs `PG[]` Mismatch)
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated admin runtime repro)*
- **Location:** `backend/src/main/java/com/studentpg/modules/admin/controller/AdminController.java:51-83,152-153`, `frontend/src/features/admin-dashboard/api/adminApi.ts:23-35`, `frontend/src/app/admin/page.tsx:36,44-48`
- **Root Cause & Evidence:** Backend returns Spring `Page<PG>` JSON object; frontend checks `Array.isArray(allPgs)` (`line 44`), always producing `[]`.
- **Fix Plan:** Align contract (`PagedResponse<PG>` / unwrap `.content`) and wire real table pagination.

#### `BUG-012` — `PGService.addPG` / `updatePG` / `deletePG` Return Errors Inside HTTP `201` / `200`
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live backend runtime repro)*
- **Location:** `backend/src/main/java/com/studentpg/modules/pg/service/PGService.java:111-113,129-131,157-160,239-241,303-308,755-762`, `backend/src/main/java/com/studentpg/modules/pg/controller/PGController.java:49-56,93-102,109-117`
- **Root Cause & Evidence:** Validation/ownership error strings are returned as `new MessageResponse(true, message)` inside HTTP `201`/`200`.
- **Fix Plan:** Throw mapped exceptions producing truthful HTTP `400`/`403`/`404` responses via `GlobalExceptionHandler`.

#### `BUG-013` — `OwnerService` Case-Sensitive `findByEmail()` & Unsafe Email Edit Without Revocation
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting Docker MongoDB runtime repro)*
- **Location:** `backend/src/main/java/com/studentpg/modules/owner/service/OwnerService.java:101,139,205,251,429,442,509,614`, `frontend/src/app/owner/profile/page.tsx:563-584`
- **Root Cause & Evidence:** 8 case-sensitive `findByEmail()` calls mismatch `findByEmailIgnoreCase()` used in auth/PG lookup; `updateMyProfile` (`line 442`) updates email without resetting `emailVerified` or incrementing `tokenVersion`.
- **Fix Plan:** Use `findByEmailIgnoreCase` everywhere; require OTP re-verification + bump `tokenVersion` on email change.

#### `BUG-014` — `/owner/settings` Profile Update Fails Validation (Missing `email` & `whatsappNumber`)
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated owner runtime repro)*
- **Location:** `frontend/src/app/owner/settings/page.tsx:73-77`, `backend/src/main/java/com/studentpg/modules/owner/dto/request/UpdateOwnerProfileRequest.java:18-35`
- **Root Cause & Evidence:** Submits `{ name, phone }` while backend enforces `@NotBlank` on `email` and `whatsappNumber`.
- **Fix Plan:** Send full required DTO fields or add a dedicated partial-update DTO.

#### `BUG-015` — Next.js Proxy `POST /api/owner/profile-image` Sends JSON to Multipart Endpoint
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live backend runtime repro)*
- **Location:** `frontend/src/app/api/owner/profile-image/route.ts:10-12`, `backend/src/main/java/com/studentpg/modules/owner/controller/OwnerController.java:193-207`
- **Root Cause & Evidence:** Forwards JSON `{ publicId, url }` to `MULTIPART_FORM_DATA_VALUE` endpoint expecting `MultipartFile image` (`415`).
- **Fix Plan:** Forward `FormData` multipart upload and unwrap `MessageResponse`.

#### `BUG-016` — Next.js Proxy `POST /api/owner/pgs/[id]/images` JSON->Multipart Mismatch + Double-Nested Responses
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live backend runtime repro)*
- **Location:** `frontend/src/app/api/owner/pgs/[id]/images/route.ts:10-16,46-54`, `frontend/src/app/api/owner/pgs/[id]/route.ts:28-33,46-51`, `frontend/src/app/api/owner/profile/route.ts:25-29`, `backend/src/main/java/com/studentpg/modules/pg/controller/PGController.java:93-102,156-168`
- **Root Cause & Evidence:** `POST /images` forwards JSON to `MULTIPART_FORM_DATA_VALUE`; `PUT` types `MessageResponse` as `PG`; `DELETE`/`profile PUT` double-nest `MessageResponse` inside `{ message: { success, message } }`. No proxy exists for `PUT /{pgId}/images`.
- **Fix Plan:** Align proxy content types and response shapes with Spring controllers.

#### `BUG-017` — Login Proxy Routes Split `Set-Cookie` on `,` & Emit Duplicate Conflicting Cookies (Unused by Login Forms)
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live backend login runtime repro)*
- **Location:** `frontend/src/app/api/auth/owner/login/route.ts:8-25,65-78`, `frontend/src/app/api/auth/admin/login/route.ts:8-25,61-74`, `frontend/src/api/backendClient.ts:15-23`, `frontend/src/auth/cookies.ts:21-29`, `frontend/src/features/auth/components/OwnerLoginForm.tsx:9,15`, `frontend/src/features/auth/components/AdminLoginForm.tsx:4,11`
- **Root Cause & Evidence:** `backendClient.ts:18` joins cookies with `', '`, login routes `.split(',')` (corrupting `Expires=Fri, ... GMT`), emit conflicting duplicate `set-cookie` headers, and forms bypass these routes via RTK Query directly.
- **Fix Plan:** Unify on one role-checked login path with clean single cookie emission compatible with Render HTTPS (`SameSite=None; Secure`) and localhost HTTP (`SameSite=Lax; Secure=false; Domain=`).

#### `BUG-018` — Orphaned Cloudinary Assets on PG Delete
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting mock/staging Cloudinary runtime repro)*
- **Location:** `backend/src/main/java/com/studentpg/modules/pg/service/PGService.java:745-770`, `backend/src/main/java/com/studentpg/modules/admin/service/AdminService.java:861-876`
- **Root Cause & Evidence:** Neither `deletePG` implementation invokes `cloudinaryService.deleteImage(...)`.
- **Fix Plan:** Delete attached Cloudinary assets on PG deletion (logging failures for retry cleanup).

#### `BUG-020` — Hardcoded Fake KPIs & Fallbacks in Admin Dashboard
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated `/admin` runtime repro — unauthenticated browser session client-redirected to `/admin/login`)*
- **Location:** `frontend/src/components/admin/AdminDashboardView.tsx:197,216,235,254`, `frontend/src/app/admin/page.tsx:38-39,183`
- **Root Cause & Evidence:** Hardcodes `"12% from last month"`, `"8% from last month"`, `"15% from last month"`, `"5 new today"`, and fallbacks `?? 12`, `?? 5`, `?? 1243`.
- **Fix Plan:** Render genuine backend values only or hide delta badges until real trend deltas exist.

#### `BUG-021` — Search Keyword Drops Structured Filters & Hardcodes `sortBy=rent`
- **Severity:** P1 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live MongoDB dataset runtime repro)*
- **Location:** `frontend/src/app/(public)/search/page.tsx:49,68-72`, `backend/src/main/java/com/studentpg/modules/search/service/SearchService.java:32-63`
- **Root Cause & Evidence:** Line `49` always sends `sortBy: 'rent'`; lines `68-72` route keyword searches exclusively to `/api/search` (ignoring `city`/`gender`/`maxRent`/amenities).
- **Fix Plan:** Combine keyword + structured filters + allowed sort keys in one backend query path.

---

### P2 — Important Functional, Responsive & Performance Bugs

#### `BUG-022` — Blocking Synchronous TTL Index Creation in `ContactController.@PostConstruct`
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `backend/src/main/java/com/studentpg/modules/app/controller/ContactController.java:77-108`
- **Root Cause & Evidence:** Phase 0 Boot Probe 2 hung `66.758s` on two synchronous 30s MongoDB `createIndex` timeouts on startup.
- **Fix Plan:** Move TTL index management out of synchronous `@PostConstruct` startup hooks.

#### `BUG-023` — `AdminLogoutButton` Redirects Admins to `/owner/login`
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated admin logout runtime repro)*
- **Location:** `frontend/src/features/auth/components/AdminLogoutButton.tsx:35`
- **Fix Plan:** Redirect to `ROUTES.ADMIN.LOGIN` and reset RTK Query state.

#### `BUG-024` — Multi-Step PG Wizards Skip Validation & `edit-pg` Defaults `roomType` to `'Single Sharing'`
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated owner runtime repro)*
- **Location:** `frontend/src/app/owner/add-pg/page.tsx:142-149`, `frontend/src/app/owner/edit-pg/[id]/page.tsx:123,372-378`
- **Fix Plan:** Enforce per-step validation and canonical backend enum values.

#### `BUG-025` — `OwnerHeader` Shows `"Pending Verification"` for `NOT_VERIFIED` & `REJECTED`
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated owner runtime repro)*
- **Location:** `frontend/src/components/owner/OwnerHeader.tsx:118-122`
- **Fix Plan:** Render accurate badge/status text for every `VerificationStatus`.

#### `BUG-026` — `AdminDashboardView` Invalid `lg:col-span-7.5`/`4.5`, Dead Time-Range Filter, 404 Preview Link & Missing Reject
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated `/admin` runtime repro)*
- **Location:** `frontend/src/components/admin/AdminDashboardView.tsx:288-307,393,482-488,519`
- **Fix Plan:** Use valid Tailwind grid spans (`7`/`5`), connect range filter to backend, add admin preview modal for `PENDING` PGs, and add inline Reject.

#### `BUG-027` — N+1 Query & Full-Collection Scan in `AdminService.getDashboardOverview()`
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting load/DB profiling with Docker MongoDB)*
- **Location:** `backend/src/main/java/com/studentpg/modules/admin/service/AdminService.java:692,756-762`
- **Fix Plan:** Replace `findAll()` + loop `findById()` with MongoDB aggregation and `findAllById()`.

#### `BUG-028` — Missing `DELETE /api/notifications/[id]` Proxy & Error Swallowing on `PATCH .../read`
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated owner runtime repro)*
- **Location:** `frontend/src/features/notification/api/notificationApi.ts:71-84`, `frontend/src/app/api/notifications/[id]/read/route.ts:46-53`
- **Fix Plan:** Add `DELETE` proxy handler (or standardize direct API path) and propagate real HTTP status codes.

#### `BUG-029` — Saved / Wishlist Feature Incomplete (`?saved=true` Ignored & Ephemeral Heart State)
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/layout/BottomNav.tsx:39-42`, `frontend/src/app/(public)/search/page.tsx:21-44`, `frontend/src/components/pg/PGCard.tsx:18,84-95`
- **Steps to Reproduce:** Open `http://127.0.0.1:3000/search?saved=true` in isolated Chromium.
- **Root Cause & Evidence:** Runtime check returned `hasSavedHeading: false` and rendered the standard search view (`PG listings are temporarily unavailable` offline state), ignoring `?saved=true`. In code, `PGCard.tsx:18` also holds `isLiked` in ephemeral `useState(false)`.
- **Fix Plan:** Implement persistent wishlist filtering for `?saved=true` or remove the Saved nav link until v1.1.

#### `BUG-030` — Five Admin Sidebar Views Are Static Placeholder Cards
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated `/admin` runtime repro)*
- **Location:** `frontend/src/app/admin/page.tsx:173-286`
- **Fix Plan:** Hide unbuilt tabs for v1 or implement real API-backed views.

#### `BUG-031` — Production Vulnerability Advisories (`zod`, `postcss` in `next`, `semver`)
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/package.json`, `frontend/package-lock.json`
- **Root Cause & Evidence:** `npm audit --omit=dev` exited `1` reporting `4 vulnerabilities (2 moderate, 2 high)`: `postcss <=8.5.22` (high, nested in `next@15.5.29`), `semver 7.0.0 - 7.8.5` (moderate), `zod <4.6.6` (high).
- **Fix Plan:** Patch `semver` safely; evaluate server-side bounds mitigation for `zod` (keeping 3.x lock) and Next `15.x` patch releases.

#### `BUG-032` — Deployment Config Mismatches (`nginx.conf`, `Dockerfile`, `docker-compose.yml`)
- **Severity:** P2 | **Evidence:** `CODE` | **Status:** SUSPECTED *(container stack not booted)*
- **Location:** `backend/nginx.conf:46`, `backend/Dockerfile:4,20,35`, `docker-compose.yml:47-51`, `backend/pom.xml:18`
- **Fix Plan:** Align CSP `connect-src` to `https://api.studentpg.in`, fix missing `application-prod.properties` / JDK version parity, and add `JWT_SECRET` to `docker-compose.yml`.

#### `BUG-039` — Homepage Mobile `320px` Hero Clips Student Image, Placeholder & `Filters` Pill
- **Severity:** P2 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED** *(NEW in isolated Chromium screenshot check)*
- **Location:** `frontend/src/components/home/MarketplaceHero.tsx` (rendered on `/`)
- **Steps to Reproduce:** Open `http://127.0.0.1:3000/` at `320x667` mobile viewport in isolated Chromium.
- **Root Cause & Evidence:** Screenshot `home_320x667.png` shows the right-side hero student image clipped at the container edge, search input placeholder truncated (`"Search locality, area or landm"`), and the third pill button (`"Filters"`) clipped to `"Filt"`. (`documentElement.scrollWidth` remained `320` due to container overflow clipping rather than horizontal page scroll.)
- **Fix Plan:** Hide/stack the hero photo cleanly below `sm:` and enable `flex-wrap` / compact labels on quick-filter pills and shorter placeholder on `320px`.

---

### P3 — Polish, Dead Code & Trust Copy

#### `BUG-019` — Unused Dead Component `SupportContactCard` Contains Fake Submit Stub *(Reclassified)*
- **Severity:** P3 | **Evidence:** `CODE` | **Status:** SUSPECTED *(runtime confirmed NOT rendered on `/support`)*
- **Location:** `frontend/src/features/support/components/SupportContactCard.tsx:6-12`
- **Root Cause & Evidence:** Isolated Chromium screenshot `support_after_submit.png` and repo-wide search confirmed `SupportContactCard` is **never imported anywhere** and `/support` renders quick-help cards linking to `/contact` instead. Still, keeping a fake `setSubmitted(true)` stub risks accidental future exposure.
- **Fix Plan:** Add to deletion candidates list (requiring founder approval) or replace if a real helpdesk ticket API is scoped.

#### `BUG-033` — `PGCard` Shows `1/0` Counter When Listing Has Zero Images
- **Severity:** P3 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live 0-image PG card runtime repro)*
- **Location:** `frontend/src/components/pg/PGCard.tsx:97-104`
- **Fix Plan:** Hide counter button when `images.length === 0`.

#### `BUG-034` — `PGDetailsView` Hardcodes `"24x7 Security"` Always Available
- **Severity:** P3 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live PG detail page runtime repro)*
- **Location:** `frontend/src/components/pg/PGDetailsView.tsx:182-185`
- **Fix Plan:** Render strictly persisted DB amenity flags.

#### `BUG-035` — Unverified Marketing Claims Rendered Across Public & Auth Pages
- **Severity:** P3 | **Evidence:** `RUNTIME` | **Status:** **CONFIRMED**
- **Location:** `frontend/src/components/home/MarketplaceHero.tsx:100`, `frontend/src/app/(auth)/owner/login/page.tsx:73-74`, plus code occurrences in `frontend/src/app/(auth)/owner/register/page.tsx:66-67`, `frontend/src/app/(public)/about/page.tsx:25,31`, and `frontend/src/app/page.tsx:17`
- **Root Cause & Evidence:** Isolated Chromium screenshots confirmed `"Trusted by 50,000+ Students"` on `/` (`home_1440x900.png`, `home_320x667.png`) and `50K+ Happy Students`, `10K+ Verified PGs`, `100+ Areas Covered`, `24/7 Helpline Active` on `/owner/login` (`owner_login_1440.png`).
- **Fix Plan:** Replace with factual Bhopal v1 copy or real DB counts.

#### `BUG-036` — Browser `alert()` Used on Owner Dashboard Delete Failure
- **Severity:** P3 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting authenticated owner runtime repro)*
- **Location:** `frontend/src/app/owner/dashboard/page.tsx:67,71`
- **Fix Plan:** Replace native `alert()` with inline dismissible error state.

#### `BUG-037` — Duplicate Unused Next.js Mail/Admin Proxy Routes & Stray Repo Artifacts
- **Severity:** P3 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting founder deletion approval)*
- **Location:** `docs/PROJECT_AUDIT.md` Section 6.
- **Fix Plan:** Review & approve deletion candidates before Phase 4 cleanup.

#### `BUG-038` — `backendClient` Overwrites Specific `401`/`403` JSON Messages
- **Severity:** P3 | **Evidence:** `CODE` | **Status:** SUSPECTED *(awaiting live backend auth runtime repro)*
- **Location:** `frontend/src/api/backendClient.ts:299-314`
- **Fix Plan:** Preserve sanitized backend error messages where safe.

---

## 5. `Not Verified` Items (Blocked by Unreachable Docker MongoDB Pipe)

The following items could **not** be tested end-to-end because `open //./pipe/dockerDesktopLinuxEngine` failed (`0` Docker/Mongo processes, port `27017` closed):

1. **Backend `88/88` Confirmation:** Currently **85/88** (`ContactControllerAtomicityTest` has 3 `Connection refused: 127.0.0.1:27017` errors).
2. **Isolated Full-Stack QA with Fake Local Data (Student, Owner, Admin):**
   - Local Spring Boot boot with dummy local MongoDB URI + mock SMTP/Brevo sink + mock Cloudinary config (zero live emails / zero prod uploads).
   - Student flows with populated DB PGs: featured listings, search/filter/sort/pagination, nearby search, PG detail gallery/pricing/`404` on unverified/pending PGs, Contact/Report Issue CAPTCHA submit.
   - Owner flows: registration/OTP/resend/forgot/reset password, login/logout/session persistence, `tokenVersion` revocation, pre-KYC & post-KYC Add PG, Edit PG, Delete PG, Settings/Profile/Avatar/KYC upload, Notifications.
   - Admin flows: login/logout, role isolation (`OWNER` vs `ADMIN`), PG Listings/Approvals table, Approve/Reject/Delete, KYC queue + authenticated document streaming + cache eviction.
3. **Interactive Edge Cases on Live Forms:** Double-click submit on API-connected forms, hard refresh mid-OTP/mid-wizard, 3G slow-network throttling, expired/tampered JWT cookie against live backend.
4. **Live Third-Party Integrations:** Real Brevo email delivery and Cloudinary upload/authenticated KYC streaming (deferred to isolated staging test).
