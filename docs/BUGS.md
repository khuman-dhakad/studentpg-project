# StudentPG Bhopal — Phase 2 Bug Register (`docs/BUGS.md`)

- **Date:** 2026-12-25
- **Branch:** `fix/production-audit-and-fixes`
- **Mode:** Audit & Bug Discovery Only — **no source code modified or fixed**
- **Live-DB / External Safety:** Zero connection to MongoDB Atlas, zero emails sent, zero Cloudinary uploads performed.

## 1. Phase 2 Execution Summary & Environment Blockers

| Check | Command / Probe | Exit / Status | Exact Observed Result |
| :--- | :--- | :---: | :--- |
| **Backend Tests** | `.\mvnw.cmd test` *(no `MONGO_URI` override; isolated by Phase 1 guard)* | `1` | **88 tests run: 85 passed, 0 failures, 3 errors, 0 skipped.** All 3 errors occurred in `ContactControllerAtomicityTest.setup:47` (`Connection refused: getsockopt` on `127.0.0.1:27017`). `TestMongoSafetyGuardTest` passed (`2/2`), confirming `.env.test.nonexistent` was loaded instead of `backend/.env`. |
| **Frontend Lint** | `npm run lint` (`eslint src tests middleware.ts`) | `0` | Passed cleanly. |
| **Frontend Type Check** | `npx tsc --noEmit` | `0` | Passed cleanly. |
| **Frontend Unit/Route Tests** | `npm test` (`vitest run`) | `0` | **6 test files passed (6), 36 tests passed (36).** |
| **Frontend Production Build** | `npm run build` | `0` | Generated **49/49 routes**. **No `ƒ Middleware` bundle emitted** (confirming `frontend/middleware.ts` is ignored). |
| **Frontend Dependency Audit** | `npm audit --omit=dev` | `1` | **4 vulnerabilities (2 moderate, 2 high):** `postcss <=8.5.22` (high, nested in `next`), `semver 7.0.0 - 7.8.5` (moderate, fixable via `npm audit fix`), `zod <4.6.6` (high). |
| **SSR Route-Guard Probe** | Local `next start` on `127.0.0.1:3000` (`BACKEND_INTERNAL_URL=http://127.0.0.1:18080`, unauthenticated) | `0` | `/` -> `200`, **`/admin` -> `200`**, **`/owner/dashboard` -> `200`**, **`/owner/add-pg` -> `200`**, `/api/auth/session` -> `200`, `/support` -> `200`, `/search?saved=true` -> `200`, `/auth/login` -> `200`. Zero server-side redirects on protected routes. |
| **Docker MongoDB Status** | `docker ps`, `docker desktop status`, `sc.exe query com.docker.service`, `wsl -l -v` | **BLOCKED** | `open //./pipe/dockerDesktopLinuxEngine: The system cannot find the file specified.`; `com.docker.service` is `STATE: 1 STOPPED`; WSL `docker-desktop` and `Ubuntu` are `Stopped` (no `mongod` in Ubuntu); port `27017` has no listener. **88/88 cannot be confirmed until Docker Desktop is running.** |
| **Browser QA (`chrome_devtools`)** | `browser` subagent `list_pages` | **BLOCKED** | `Could not find DevToolsActivePort for chrome at C:\Users\hp\AppData\Local\Google\Chrome\User Data\DevToolsActivePort` (`ENOENT`). Live visual/viewport/interaction QA requires Chrome remote debugging (`chrome://inspect/#remote-debugging`). |

---

## 2. Status Legend
- **CONFIRMED:** Reproduced via command execution, build output, HTTP SSR probe, or conclusively proven directly from source code paths.
- **SUSPECTED:** Strong code indicator that requires live runtime/DB/browser execution to confirm end-to-end impact.
- **Not Verified:** Runtime flow blocked by Docker MongoDB being stopped, Chrome remote debugging being unavailable, or mock external providers not yet exercised live.

---

## 3. Confirmed & Suspected Bugs (Sorted by Severity: P0 → P3)

### P0 — Production & Security Blockers

#### `BUG-001` — Next.js Edge Middleware Misplaced & Ignored (`middleware.ts` Outside `src/`)
- **Severity:** P0 | **Status:** CONFIRMED (Build + Live SSR Probe)
- **Location:** `frontend/middleware.ts:1-92`
- **Steps to Reproduce:**
  1. Run `npm run build` in `frontend/`. Observe route summary omits `ƒ Middleware`.
  2. Start production server (`next start`) and request `GET http://127.0.0.1:3000/admin`, `/owner/dashboard`, `/owner/add-pg` with no cookies and redirects disabled.
- **Root Cause & Evidence:** Because the App Router lives under `frontend/src/app/`, Next.js only compiles `frontend/src/middleware.ts`. Live probe returned `HTTP 200` for `/admin` (`11615` bytes), `/owner/dashboard` (`27415` bytes), and `/owner/add-pg` (`19542` bytes) instead of redirecting to login.
- **Fix Plan:** Move to `frontend/src/middleware.ts` (fix together with `BUG-002` and `BUG-003`), verify `ƒ Middleware` appears in `next build`, and verify unauthenticated `307`/`302` redirects.

#### `BUG-002` — JWT Signing Algorithm Mismatch (`HS256` Frontend vs `HS512` Backend)
- **Severity:** P0 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/auth/jwt.ts:47-53`, `backend/src/main/java/com/studentpg/security/jwt/JwtService.java:66,121-127`
- **Steps to Reproduce:** Configure an identical 64-byte `JWT_SECRET` on backend and frontend, issue a token from `JwtService.generateToken(...)`, and pass it to `decodeAndVerifyTokenLifecycle(token)`.
- **Root Cause & Evidence:** `JwtService.java:127` uses `Keys.hmacShaKeyFor(keyBytes)` and `.signWith(getSigningKey())` (line `66`), which JJWT `0.12.x` selects as `HS512` for `>= 64`-byte keys (or `HS384` for 48–63 bytes). `frontend/src/auth/jwt.ts:51` hardcodes `algorithms: ['HS256']` inside `jwtVerify(...)`, causing valid backend tokens to be rejected as expired/invalid once middleware executes.
- **Fix Plan:** Pin an explicit matching algorithm (`HS512` with `>= 64`-byte key, or agreed HS algorithm) in both `JwtService.java` and `jwt.ts`, and add a cross-verification regression test.

#### `BUG-003` — Missing `JWT_SECRET` in `frontend/.env` & `docker-compose.yml`
- **Severity:** P0 | **Status:** CONFIRMED (Env Key Audit + Code Inspection)
- **Location:** `frontend/src/auth/jwt.ts:13-23`, `frontend/.env` *(key-name check only; no values printed)*, `docker-compose.yml:47-51`
- **Steps to Reproduce:** Inspect configured env key names in `frontend/.env` (`MAIL_HOST, MAIL_PORT, MAIL_USERNAME, MAIL_PASSWORD, MAIL_FROM, BACKEND_URL, AUTH_COOKIE_NAME, COOKIE_SECRET, NEXT_PUBLIC_CLOUDINARY_CLOUD_NAME, NEXT_PUBLIC_CLOUDINARY_UPLOAD_PRESET, NEXT_PUBLIC_API_URL, EMAIL_USER, EMAIL_PASS`) and `docker-compose.yml:47-51`.
- **Root Cause & Evidence:** `jwt.ts:14` reads `process.env.JWT_SECRET` and throws if missing (`lines 16-20`). Neither `frontend/.env` (which still has unused `COOKIE_SECRET`) nor `docker-compose.yml` (`frontend` service) supplies `JWT_SECRET`. Also `frontend/.env` omits `BACKEND_INTERNAL_URL` and `NEXT_PUBLIC_APP_URL`.
- **Fix Plan:** Configure server-side `JWT_SECRET` (never `NEXT_PUBLIC_`) identically in Vercel, Render, local `frontend/.env`, and `docker-compose.yml`.

#### `BUG-004` — Backend Missing Public Visibility Double Gate (`APPROVED` AND Owner `VERIFIED` & `active`)
- **Severity:** P0 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/modules/student/service/StudentService.java:61-66,82,158-174,189-193,214-218,233-237,263-264,328-331`, `backend/src/main/java/com/studentpg/modules/search/service/SearchService.java:50,56`
- **Steps to Reproduce:** Query any public browse/detail/nearby/suggestion/filter/search endpoint when a PG has `approvalStatus = APPROVED` and its owner has `verificationStatus != VERIFIED` or `active = false`.
- **Root Cause & Evidence:** Every query in `StudentService` and `SearchService` filters strictly on `approvalStatus == APPROVED`. Even `StudentService.getPGDetails` (`169-174`) loads `owner` without verifying `owner.isActive() && owner.getVerificationStatus() == VerificationStatus.VERIFIED`.
- **Fix Plan:** Enforce the double gate (`pg.approvalStatus == APPROVED` AND `owner.verificationStatus == VERIFIED` AND `owner.active == true`) inside every public query and detail lookup on the backend (plus add a denormalized field via approved migration plan, or verified owner-ID filter) and write regression tests covering unverified/rejected/inactive owners.

#### `BUG-005` — Pre-KYC PG Submission Blocked (Contradicts Confirmed Founder Rule)
- **Severity:** P0 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/modules/pg/service/PGService.java:125-127`, `frontend/src/app/owner/add-pg/page.tsx:233-244`
- **Steps to Reproduce:** Log in as a verified-email owner whose `verificationStatus` is `NOT_VERIFIED` or `PENDING`, visit `/owner/add-pg`, or call `POST /api/owner/pgs`.
- **Root Cause & Evidence:** Both backend (`PGService.java:125-127` throws `IllegalStateException("Please verify yourself, then list your PG.")`) and frontend (`add-pg/page.tsx:233` renders blocker UI `"Please verify yourself first"`) prevent pre-KYC creation. Founder decision locked in `AGENTS.md`: verified-email owners MUST be allowed to submit `PENDING` PGs before KYC; public visibility is blocked until both KYC `VERIFIED` and PG `APPROVED`.
- **Fix Plan:** Remove the pre-KYC block in `PGService.addPG` and `add-pg/page.tsx`, display an informational banner explaining the PG stays private until KYC + Admin approval, and rely strictly on `BUG-004` backend double gate.

#### `BUG-006` — Backend Fails Boot When `CAPTCHA_SECRET` Is Missing in `backend/.env`
- **Severity:** P0 | **Status:** CONFIRMED (Env Key Audit + Phase 0 Boot Probe)
- **Location:** `backend/src/main/resources/application.properties:120`, `backend/src/main/java/com/studentpg/modules/app/controller/ContactController.java:61-62,79-81`, `backend/.env` *(key-name check only)*
- **Steps to Reproduce:** Inspect key names in `backend/.env` (`CAPTCHA_SECRET` is absent) and start `java -jar target/backend-0.0.1-SNAPSHOT.jar`.
- **Root Cause & Evidence:** `application.properties:120` requires `CAPTCHA_SECRET` with no fallback (good for security), so booting with the current local `backend/.env` crashes immediately with `PlaceholderResolutionException`.
- **Fix Plan:** Add a rotated random `CAPTCHA_SECRET` (>= 32 chars) to local `backend/.env`, Render, and Docker `.env` (never commit).

#### `BUG-007` — Historical Secrets Committed in Git History (`MONGO_URI` & `CAPTCHA_SECRET`)
- **Severity:** P0 | **Status:** CONFIRMED (`git log --all` Phase 1 Scan)
- **Location:** `backend/src/main/resources/application.properties` (historical commits `190f1b4`, `24f8ba2` Atlas `MONGO_URI`; `685958e` through pre-`b46f5bb` CAPTCHA fallback literal)
- **Root Cause & Evidence:** Although removed from `HEAD` (`bcb6a26`, `b46f5bb`), historical values remain recoverable from repository git history. (No secret values printed.)
- **Fix Plan:** Rotate MongoDB Atlas DB credentials and `CAPTCHA_SECRET` immediately in production/staging before launch.

#### `BUG-008` — Fake Synthetic Room-Type Prices (`1.25x` / `0.82x` Multipliers)
- **Severity:** P0 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/components/pg/PGDetailsView.tsx:201-218`
- **Steps to Reproduce:** Open any PG detail view with a numeric `rent`.
- **Root Cause & Evidence:** `PGDetailsView.tsx` fabricates `Single Room` as `Math.round(baseRent * 1.25)` (`line 205`) and `Triple Sharing` as `Math.round(baseRent * 0.82)` (`line 215`) from a single `listing.rent` value instead of reading genuine per-room prices from MongoDB.
- **Fix Plan:** Present DB schema **migration plan** (adding real per-room pricing fields with backfill & rollback) for founder approval first; then update backend DTO/forms and render strictly persisted prices.

---

### P1 — Critical Functional & Security Bugs

#### `BUG-009` — Auth Rate-Limit Bypass via Left-Most `X-Forwarded-For` Spoofing & Broad RFC1918 Trust
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/security/filter/AuthRateLimitingFilter.java:116-124,142-149`
- **Steps to Reproduce:** Send `POST /api/auth/login` behind a trusted proxy (Render/Nginx/Vercel) with rotating forged headers `X-Forwarded-For: 203.0.113.1`, `203.0.113.2`, etc.
- **Root Cause & Evidence:** Line `119` parses `xForwardedFor.split(",")[0].trim()` (the attacker-controlled left-most IP rather than the trusted right-most hop). Line `144` also blindly trusts every `isSiteLocalAddress()` private IP rather than only configured `trustedProxies`.
- **Fix Plan:** Restrict proxy trust strictly to configured proxy IPs/CIDRs and extract client IP walking right-to-left skipping trusted proxies. Add spoofed-XFF regression tests.

#### `BUG-010` — `AdminService` Missing `@CacheEvict` on Owner KYC Approve / Reject
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/modules/admin/service/AdminService.java:140-165`
- **Steps to Reproduce:** Approve or reject an owner's KYC after public caches (`approvedPgs`, `pgDetails`, `searchSuggestions`, `pgSearch`) are populated.
- **Root Cause & Evidence:** Unlike `approvePG` (`line 279`), `rejectPG` (`line 435`), and `deletePG` (`line 857`), neither `approveOwnerVerification` (`line 140`) nor `rejectOwnerVerification` (`line 152`) carries `@CacheEvict`, leaving rejected/verified owners' PGs stale in public Caffeine caches.
- **Fix Plan:** Add `@CacheEvict(value = {"approvedPgs", "pgDetails", "searchSuggestions", "pgSearch"}, allEntries = true)` to both methods and cover with unit tests.

#### `BUG-011` — Admin PG Listings & Approvals Table Always Empty (`Page<PG>` vs `PG[]` Mismatch)
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/modules/admin/controller/AdminController.java:51-83,152-153`, `frontend/src/features/admin-dashboard/api/adminApi.ts:23-35`, `frontend/src/app/admin/page.tsx:36,44-48`
- **Steps to Reproduce:** Open `/admin` and switch to PG Listings or Approvals tab.
- **Root Cause & Evidence:** Backend `GET /api/admin/pgs` and `/pending` return Spring `Page<PG>` JSON (`{ content: [...], totalElements, totalPages }`). `adminApi.ts` types both as `PG[]`, and `admin/page.tsx:44` evaluates `Array.isArray(allPgs) ? ... : []`, which is always `false`, rendering an empty table.
- **Fix Plan:** Align return type to `PagedResponse<PG>` on backend (or unwrap `content` properly in `adminApi.ts` + add real pagination controls in `/admin`).

#### `BUG-012` — `PGService.addPG` / `updatePG` / `deletePG` Return Errors Inside HTTP `201` / `200`
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/modules/pg/service/PGService.java:111-113,129-131,157-160,239-241,303-308,755-762`, `backend/src/main/java/com/studentpg/modules/pg/controller/PGController.java:49-56,93-102,109-117`
- **Steps to Reproduce:** Submit a PG with `< 5` images or delete a non-owned/non-existent PG ID.
- **Root Cause & Evidence:** `PGService` returns plain error strings (`"At least 5 images are required."`, `"PG not found or access denied."`), and `PGController` wraps them unconditionally in `HttpStatus.CREATED` / `OK` with `new MessageResponse(true, message)`! Frontend `response.ok` checks treat failures as success.
- **Fix Plan:** Throw `IllegalArgumentException` / `ResourceNotFoundException` / `SecurityException` mapped by `GlobalExceptionHandler` to HTTP `400` / `404` / `403`.

#### `BUG-013` — `OwnerService` Case-Sensitive `findByEmail()` & Unsafe Email Edit Without Revocation
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/modules/owner/service/OwnerService.java:101,139,205,251,429,442,509,614`, `frontend/src/app/owner/profile/page.tsx:563-584`
- **Steps to Reproduce:** Register or look up an owner with mixed-case email, or change email via `/owner/profile` (`PUT /api/owners/profile`).
- **Root Cause & Evidence:** `OwnerService` uses case-sensitive `ownerRepository.findByEmail(...)` (8 call sites), inconsistent with `findByEmailIgnoreCase(...)` in auth/PG lookup. Furthermore, `updateMyProfile` (`lines 429-455`) overwrites `owner.setEmail(newEmail)` without resetting `emailVerified = false`, sending OTP re-verification, or incrementing `tokenVersion` (`lines 490, 664` do this only on password change/reset).
- **Fix Plan:** Switch all 8 call sites to `findByEmailIgnoreCase`; on email change, either disallow direct change without OTP verification flow or reset `emailVerified=false`, increment `tokenVersion`, and require re-verification.

#### `BUG-014` — `/owner/settings` Profile Update Fails Validation (Missing `email` & `whatsappNumber`)
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/app/owner/settings/page.tsx:73-77`, `backend/src/main/java/com/studentpg/modules/owner/dto/request/UpdateOwnerProfileRequest.java:18-35`
- **Steps to Reproduce:** Submit the Profile Details form on `/owner/settings`.
- **Root Cause & Evidence:** Frontend sends only `JSON.stringify({ name, phone })`, whereas `UpdateOwnerProfileRequest` requires `@NotBlank` `email` and `@NotBlank` `whatsappNumber` (`^[6-9]\d{9}$`), guaranteeing HTTP `400`.
- **Fix Plan:** Include `email` and `whatsappNumber` in the settings payload (or introduce a dedicated DTO for partial profile updates) and display field-level errors.

#### `BUG-015` — Next.js Proxy `POST /api/owner/profile-image` Sends JSON to Multipart Endpoint
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/app/api/owner/profile-image/route.ts:10-12`, `backend/src/main/java/com/studentpg/modules/owner/controller/OwnerController.java:193-207`
- **Steps to Reproduce:** Call `POST /api/owner/profile-image` with JSON `{ publicId, url }`.
- **Root Cause & Evidence:** Proxy reads `request.json()` and posts JSON to `/api/owners/profile-image`, which requires `consumes = MediaType.MULTIPART_FORM_DATA_VALUE` with `@RequestParam("image") MultipartFile`, causing `415 Unsupported Media Type`. Also types `MessageResponse` response as `<string>`.
- **Fix Plan:** Forward incoming `FormData` (`multipart/form-data`) cleanly and return unwrapped backend `MessageResponse`.

#### `BUG-016` — Next.js Proxy `POST /api/owner/pgs/[id]/images` Sends JSON to Multipart Endpoint + Double-Nested Responses
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/app/api/owner/pgs/[id]/images/route.ts:10-16,46-54`, `frontend/src/app/api/owner/pgs/[id]/route.ts:28-33,46-51`, `frontend/src/app/api/owner/profile/route.ts:25-29`, `backend/src/main/java/com/studentpg/modules/pg/controller/PGController.java:93-102,156-168`
- **Steps to Reproduce:** Call `POST /api/owner/pgs/{id}/images` with JSON array `[{ publicId, url }]` or call `PUT /api/owner/pgs/{id}`, `DELETE /api/owner/pgs/{id}`, `DELETE /api/owner/pgs/{id}/images`, `PUT /api/owner/profile`.
- **Root Cause & Evidence:** `POST /images` sends JSON to a `MULTIPART_FORM_DATA_VALUE` Spring endpoint (`415`). `PUT /api/owner/pgs/[id]` types the return as `PG` even though `PGController.updatePG` returns `MessageResponse`. The `DELETE` and `profile PUT` routes wrap `MessageResponse` objects inside `{ message: { success, message } }`. No Next.js proxy route exists for `PUT /api/owner/pgs/{id}/images` (`PGController.replaceImage`).
- **Fix Plan:** Align all proxy handlers to match Spring Boot content types (`FormData` where multipart) and `MessageResponse` JSON shape; add regression tests in `frontend/tests/api/`.

#### `BUG-017` — Login Proxy Routes Split `Set-Cookie` on `,` & Emit Duplicate Conflicting Cookies (Unused by Login Forms)
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/app/api/auth/owner/login/route.ts:8-25,65-78`, `frontend/src/app/api/auth/admin/login/route.ts:8-25,61-74`, `frontend/src/api/backendClient.ts:15-23`, `frontend/src/auth/cookies.ts:21-29`, `frontend/src/features/auth/components/OwnerLoginForm.tsx:9,15`, `frontend/src/features/auth/components/AdminLoginForm.tsx:4,11`
- **Root Cause & Evidence:**
  1. `backendClient.ts:18` joins `getSetCookie()` with `', '`, and both login route handlers call `.split(',')` — which breaks cookies containing `Expires=Fri, 25 Dec ... GMT`.
  2. Both routes call `setAuthCookie(accessToken)` (`SameSite=None`/`Secure` in prod, `Lax`/insecure in dev, no `Domain`) **AND** forward raw backend `set-cookie` (`COOKIE_DOMAIN=.studentpg.in` in local `backend/.env`!), producing conflicting duplicate cookies.
  3. Both `OwnerLoginForm` and `AdminLoginForm` use `useLoginMutation()` directly against `BACKEND_API_URL`, bypassing the role-checking Next.js proxy routes entirely.
- **Fix Plan:** Pick one clean login architecture, stop joining/splitting `Set-Cookie` on `,`, remove duplicate `set-cookie` forwarding, and align cookie attributes between Render HTTPS prod (`SameSite=None; Secure; HttpOnly`) and localhost HTTP (`SameSite=Lax; Secure=false; Domain=`).

#### `BUG-018` — Orphaned Cloudinary Assets on PG Delete
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/modules/pg/service/PGService.java:745-770`, `backend/src/main/java/com/studentpg/modules/admin/service/AdminService.java:861-876`
- **Root Cause & Evidence:** Both `PGService.deletePG` and `AdminService.deletePG` remove the MongoDB `PG` document without calling `cloudinaryService.deleteImage(...)` for attached images, leaking cloud storage permanently.
- **Fix Plan:** Capture `pg.getImages()` before delete and destroy all associated Cloudinary assets (logging failures for async retry/cleanup).

#### `BUG-019` — `SupportContactCard` Is a Fake Stub (Zero API Call / Persistence)
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/features/support/components/SupportContactCard.tsx:9-12,21-24`
- **Steps to Reproduce:** Fill out the Direct Assistance Desk form on `/support` and click `"Submit Support Ticket"`.
- **Root Cause & Evidence:** `handleSupportTicketSubmit` executes strictly `e.preventDefault(); setSubmitted(true);` and displays `"Support Request Registered"` with zero network request, DB save, or email sent.
- **Fix Plan:** Wire the form to the real backend support/contact pipeline with CAPTCHA, validation, loading, and error states (or replace with a direct link to `/contact`).

#### `BUG-020` — Hardcoded Fake KPIs, Growth Percentages & Fallbacks in Admin Dashboard
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/components/admin/AdminDashboardView.tsx:197,216,235,254`, `frontend/src/app/admin/page.tsx:38-39,183`
- **Root Cause & Evidence:**
  - `AdminDashboardView.tsx` renders static badges `"12% from last month"`, `"8% from last month"`, `"15% from last month"`, `"5 new today"` regardless of backend `AdminDashboardOverviewResponse` (`pgsGrowth = 0.0`, `ownersGrowth = 0.0`, `studentsGrowth = 0.0` in `AdminService.java:684-686`).
  - `admin/page.tsx:38-39,183` falls back to `?? 12` pending approvals, `?? 5` unread notifications, and `?? 1243` students.
- **Fix Plan:** Render real values from API only (or omit growth/trend badges until real historical delta computation exists).

#### `BUG-021` — Search Keyword Drops Structured Filters & Hardcodes `sortBy=rent`
- **Severity:** P1 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/app/(public)/search/page.tsx:49,68-72`, `backend/src/main/java/com/studentpg/modules/search/service/SearchService.java:32-63`
- **Steps to Reproduce:** Visit `/search?q=MP+Nagar&gender=FEMALE&maxRent=6000` or select a non-rent sort option.
- **Root Cause & Evidence:** Line `49` always sends `sortBy: sortValue === 'rent' ? 'rent' : 'rent'`. Lines `68-72` branch exclusively between `/api/search` (text only, ignores all filters) and `/api/student/pgs/filter` (ignores `q`).
- **Fix Plan:** Support combined keyword + structured filters + allowed sort keys in one backend endpoint and pass all params through `search/page.tsx`.

---

### P2 — Important Functional, Contract & Performance Bugs

#### `BUG-022` — Blocking Synchronous TTL Index Creation in `ContactController.@PostConstruct`
- **Severity:** P2 | **Status:** CONFIRMED (Phase 0 Boot Probe + Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/modules/app/controller/ContactController.java:77-108`
- **Root Cause & Evidence:** Two synchronous `createIndex(...)` calls run inside `@PostConstruct`; when MongoDB is unreachable, boot hangs ~60 seconds (`66.758s` observed in Phase 0 Boot Probe 2).
- **Fix Plan:** Move TTL index management out of blocking startup hooks (explicit index migration script or non-blocking init with clear readiness handling).

#### `BUG-023` — `AdminLogoutButton` Redirects Admins to `/owner/login`
- **Severity:** P2 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/features/auth/components/AdminLogoutButton.tsx:35`
- **Root Cause & Evidence:** Calls `router.replace(ROUTES.OWNER.LOGIN)` instead of `ROUTES.ADMIN.LOGIN`.
- **Fix Plan:** Redirect to `ROUTES.ADMIN.LOGIN` and clear RTK Query cache (`baseApi.util.resetApiState()`).

#### `BUG-024` — Multi-Step PG Wizards Skip Validation & `edit-pg` Uses Invalid Default `roomType`
- **Severity:** P2 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/app/owner/add-pg/page.tsx:142-149`, `frontend/src/app/owner/edit-pg/[id]/page.tsx:123,372-378`
- **Root Cause & Evidence:** `add-pg` `nextStep()` only validates Step 4 (`selectedFiles.length < 5`), letting owners advance through empty mandatory Steps 1–3 & 5. `edit-pg` `nextStep()` validates nothing and initializes `roomType: 'Single Sharing'` (`line 123`) instead of canonical backend enum value.
- **Fix Plan:** Add per-step validation matching backend rules and canonical enum values.

#### `BUG-025` — `OwnerHeader` Shows `"Pending Verification"` for `NOT_VERIFIED` & `REJECTED`
- **Severity:** P2 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/components/owner/OwnerHeader.tsx:118-122`
- **Root Cause & Evidence:** Renders ternary `profile?.verificationStatus === 'VERIFIED' ? <OwnerVerificationBadge compact /> : <span>Pending Verification</span>`, misleading unverified/rejected owners.
- **Fix Plan:** Render accurate labels/badges for `VERIFIED`, `PENDING`, `REJECTED`, and `NOT_VERIFIED`.

#### `BUG-026` — `AdminDashboardView` Invalid Tailwind Grid Classes, Dead Time-Range Filter, View Link 404 & Missing Reject Button
- **Severity:** P2 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/components/admin/AdminDashboardView.tsx:288-307,393,482-488,519`
- **Root Cause & Evidence:**
  - `lg:col-span-7.5` (`line 393`) and `lg:col-span-4.5` (`line 519`) are invalid Tailwind CSS v3 classes (ignored silently, breaking desktop 2-column grid).
  - Time-range dropdown (`288-307`) mutates local React label only without refetching data.
  - Pending PG `"View"` link (`line 483`) opens public `/pg/{id}`, which returns 404 for `PENDING` PGs.
  - Inline overview queue only has `"Approve"` (no Reject + reason).
- **Fix Plan:** Use `lg:col-span-7` / `lg:col-span-5` (or `8`/`4`), hook time-range param to backend overview API, open an authenticated admin preview modal, and add inline Reject.

#### `BUG-027` — N+1 Database Query & Full-Collection Scan in `AdminService.getDashboardOverview()`
- **Severity:** P2 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/src/main/java/com/studentpg/modules/admin/service/AdminService.java:692,756-762`
- **Root Cause & Evidence:** Calls `pgRepository.findAll()` into JVM memory (`line 692`) to aggregate stats/trends/localities, and executes `ownerRepository.findById(p.getOwnerId())` inside a loop (`line 759`).
- **Fix Plan:** Replace with MongoDB aggregation pipelines (`count`/`group`/`facet`) and batch `ownerRepository.findAllById(...)`.

#### `BUG-028` — Missing `DELETE /api/notifications/[id]` Proxy & Error Swallowing on `PATCH .../read`
- **Severity:** P2 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/features/notification/api/notificationApi.ts:71-84`, `frontend/src/app/api/notifications/[id]/read/route.ts:46-53`
- **Root Cause & Evidence:** No Next.js proxy handler exists for `DELETE /api/notifications/[id]`. `PATCH .../read` `catch` block maps all backend failures (`401`/`403`/`404`) to HTTP `500`.
- **Fix Plan:** Add `DELETE` handler or document direct RTK Query path consistently, and propagate real `err.status`.

#### `BUG-029` — Saved / Wishlist Feature Incomplete (`?saved=true` Ignored & Ephemeral Heart State)
- **Severity:** P2 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/components/layout/BottomNav.tsx:39-42`, `frontend/src/app/(public)/search/page.tsx:21-44`, `frontend/src/components/pg/PGCard.tsx:18,84-95`
- **Root Cause & Evidence:** Mobile bottom nav links `Saved` to `/search?saved=true`, which `search/page.tsx` completely ignores. `PGCard` keeps `isLiked` in ephemeral component `useState(false)` (lost on refresh and not synced with `PGDetailsView`).
- **Fix Plan:** Either back wishlist with persistent storage/API and filter on `?saved=true`, or hide the Saved tab until v1.1.

#### `BUG-030` — Five Admin Sidebar Views Are Static Placeholder Cards
- **Severity:** P2 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/app/admin/page.tsx:173-286`
- **Root Cause & Evidence:** `Students`, `Reports`, `Enquiries`, `Users`, and `Settings` tabs render static copy (`1243` fallback) and a `"Return to Dashboard"` button with no backend data.
- **Fix Plan:** Hide unbuilt tabs for v1 or implement real API-backed views after Phase 3 scoping.

#### `BUG-031` — Production Vulnerability Advisories (`zod`, `postcss` in `next`, `semver`)
- **Severity:** P2 | **Status:** CONFIRMED (`npm audit --omit=dev`, exit code `1`)
- **Location:** `frontend/package.json`, `frontend/package-lock.json`
- **Root Cause & Evidence:** `4 vulnerabilities (2 moderate, 2 high)`: `postcss <=8.5.22` (high, nested under `next@15.5.29`), `semver 7.0.0 - 7.8.5` (moderate, fixable via `npm audit fix`), `zod <4.6.6` (high, major upgrade required).
- **Fix Plan:** Fix `semver` within semver range; evaluate `zod` server-side bounds mitigation (keeping stack lock on `3.x`) and Next `15.x` patch releases without crossing major versions unapproved.

#### `BUG-032` — Deployment Config Mismatches (`nginx.conf`, `Dockerfile`, `docker-compose.yml`)
- **Severity:** P2 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `backend/nginx.conf:46`, `backend/Dockerfile:4,20,35`, `docker-compose.yml:47-51`, `backend/pom.xml:18`
- **Root Cause & Evidence:**
  - `nginx.conf:46` hardcodes obsolete `connect-src 'self' https://studentpg-backend.onrender.com;` instead of `https://api.studentpg.in`.
  - `Dockerfile:35` sets `SPRING_PROFILES_ACTIVE=prod` though no `application-prod.properties` exists, and compiles/runs JDK `21` while `pom.xml:18` targets Java `17`.
  - `docker-compose.yml` omits `JWT_SECRET` on the `frontend` service.
- **Fix Plan:** Update all deployment manifests to match Vercel (`studentpg.in`) + Render (`api.studentpg.in`) topology.

---

### P3 — Polish, Trust Copy & Minor UX Bugs

#### `BUG-033` — `PGCard` Shows `1/0` Counter When Listing Has Zero Images
- **Severity:** P3 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/components/pg/PGCard.tsx:97-104`
- **Root Cause & Evidence:** Button renders `1/{images.length}` unconditionally and calls `openGallery`, opening an empty modal if `images.length === 0`.
- **Fix Plan:** Hide the photo counter button when `images.length === 0`.

#### `BUG-034` — `PGDetailsView` Hardcodes `"24x7 Security"` Always Available
- **Severity:** P3 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/components/pg/PGDetailsView.tsx:182-185`
- **Root Cause & Evidence:** `available: listing.powerBackup || true` forces `"24x7 Security"` to display on every PG even when unverified/absent.
- **Fix Plan:** Show strictly real persisted amenities from the database.

#### `BUG-035` — Unverified Marketing Claims on Owner Login Page
- **Severity:** P3 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/app/(auth)/owner/login/page.tsx:72-77`
- **Root Cause & Evidence:** Hardcodes `'50K+' Happy Students`, `'10K+' Verified PGs`, `'100+' Areas Covered`, `'24/7' Helpline Active`.
- **Fix Plan:** Replace with real DB counts or factual Bhopal-only v1 copy without fabricated statistics.

#### `BUG-036` — Browser `alert()` Used on Owner Dashboard Delete Failure
- **Severity:** P3 | **Status:** CONFIRMED (Code Inspection)
- **Location:** `frontend/src/app/owner/dashboard/page.tsx:67,71`
- **Root Cause & Evidence:** Delete error displays native blocking `alert(...)` instead of an inline banner/toast.
- **Fix Plan:** Show accessible inline error feedback with retry option.

#### `BUG-037` — Duplicate Unused Next.js Mail & Admin Proxy Routes + Stray Files
- **Severity:** P3 | **Status:** CONFIRMED (Code Inspection — *awaiting founder deletion approval*)
- **Location:** `docs/PROJECT_AUDIT.md` Section 6 (`frontend/src/app/api/contact/route.ts`, `report-issue/route.ts`, `api/admin/[id]/*`, `backend/cp.txt`, 5 committed `.class` files, root `package.json`, `memories/session/auth-dependency-map.md`, `useAuth.ts`, `/auth/login`).
- **Fix Plan:** Review Section 6 of `docs/PROJECT_AUDIT.md` and approve individually before Phase 4 cleanup.

#### `BUG-038` — `backendClient` Missing Specific 401/403 Error Body Passthrough
- **Severity:** P3 | **Status:** SUSPECTED (Code Inspection)
- **Location:** `frontend/src/api/backendClient.ts:299-314`
- **Root Cause & Evidence:** Replaces backend 401/403 JSON messages (such as `"Please verify your email first"` or `"Account is disabled"`) with generic `ERROR_MESSAGES.UNAUTHORIZED` / `FORBIDDEN`. Needs live end-to-end verification in login/auth flows.
- **Fix Plan:** Preserve sanitized backend error messages on 401/403 where safe (without leaking user existence on invalid credentials).

---

## 4. `Not Verified` Items (Blocked by Docker MongoDB & Chrome Remote Debugging)

These flows could **not** be run live in Phase 2 and MUST be verified once Docker Desktop (`mongo:7` on `127.0.0.1:27017`) and Chrome remote debugging (`chrome://inspect/#remote-debugging`) are enabled:

1. **Backend `88/88` Confirmation (`ContactControllerAtomicityTest` — 3 `@DataMongoTest` cases):** Currently `85/88` (`3` errors on `127.0.0.1:27017 Connection refused`).
2. **Full Student End-to-End Flows (Local MongoDB + Fake Data):**
   - Homepage featured PGs rendering real `APPROVED` + `VERIFIED` listings vs empty state
   - Search, filter, sort, pagination, special characters (`<script>`, `{"$ne":""}`), nearby geolocation search
   - PG Detail lightbox navigation, WhatsApp/call inquiry link, `404` for `PENDING`/unverified-owner PG
   - Contact Us & Report Issue CAPTCHA fetch/refresh, honeypot rejection, invalid/oversized attachment rejection (with mock SMTP/Brevo & mock Cloudinary)
3. **Full Owner End-to-End Flows (Local MongoDB + Mock Email/Cloudinary):**
   - Owner registration, OTP verification (mock email sink), resend cooldown, hard refresh state survival
   - Owner login (valid, invalid password, unverified email, case-insensitive email, localhost cookie persistence across `F5`, expired/tampered cookie)
   - Forgot / reset password invalidating old JWT (`tokenVersion`)
   - Add PG pre-KYC & post-KYC, image upload validation, Edit PG, Delete PG
   - Profile update, password change, avatar upload, KYC document submission
   - Notification bell count, mark-as-read, delete
4. **Full Admin End-to-End Flows (Local MongoDB + Fake Admin):**
   - Admin login/logout, role isolation (`OWNER` attempting `/admin` and vice versa)
   - PG moderation (approve, reject with reason, delete)
   - Owner KYC verification queue, authenticated document streaming, approve/reject cache eviction
5. **Responsive Viewport & Console/Network Telemetry QA:**
   - Visual checks across `320x667`, `390x844`, `768x1024`, and `1440x900` (horizontal overflow, bottom nav overlap, clipped modals, contrast, keyboard focus, double-click submit protection, 3G slow-network loading states).
   - *Tooling note from `browser` subagent:* Enabled `chrome_devtools` toolset currently exposes `take_snapshot`, `get_console_message`, `get_network_request`, `resize_page`, `click`, `fill`, etc. (does not expose `evaluate_script`, `list_console_messages`, `list_network_requests`, or `take_screenshot`).
6. **Live Third-Party Integrations:** Brevo SMTP/API delivery and Cloudinary upload/authenticated KYC streaming (explicitly deferred to controlled staging test with real non-prod keys).
