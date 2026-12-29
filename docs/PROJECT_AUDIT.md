# StudentPG Bhopal — Project Architecture & Baseline Audit (Phase 0 + Phase 1 Update)

- **Audit Date:** 2026-12-24
- **Git Branch:** `fix/production-audit-and-fixes` (branched from `fix/production-readiness` at `c9b9325c080ca423f37bc4194eae451a6bd2f1af`)
- **Audit Mode:** Complete Full-File Read & Safe Isolation Verification (no product code modified yet; test-DB safety guard added in `backend/src/test/`)
- **Local Toolchain Observed:** Node `v22.20.0`, npm `10.9.3`, Java `21.0.12`, Docker `29.9.3` / Compose `v5.7.1` (`com.docker.service` stopped — requires elevated/GUI launch by user), local `mongod` service **not installed**

---

## 1. Executive Summary & Confirmed Decisions

StudentPG Bhopal is a full-stack PG (Paying Guest) accommodation discovery and listing platform connecting students in Bhopal directly with property owners (zero brokerage) under administrator moderation.

### 1.1 Confirmed Founder Business Rules (Locked for Phases 1–6)
1. **Production Deployment Target:** **Vercel** (frontend at `studentpg.in` & `www.studentpg.in`) + **Render** (backend at `api.studentpg.in`). Cookies and CORS MUST support both cross-origin HTTPS (`studentpg.in` `<->` `api.studentpg.in`) and local HTTP (`localhost:3000` `<->` `localhost:8080`).
2. **City Scope (`v1`):** Strictly **Bhopal only**, keeping data models, filters, and UI extensible so more cities can be added later cleanly.
3. **Owner KYC vs. PG Listing Flow:** Verified-email Owners MAY submit PGs (`PENDING`) **before KYC**. Public visibility MUST be enforced on the **backend** ONLY when **BOTH** Owner `verificationStatus == VERIFIED` (and `active == true`) **AND** PG `approvalStatus == APPROVED`.
4. **Real Room Pricing:** Remove fake derived price multipliers (`1.25x` / `0.82x` in `PGDetailsView.tsx`). Store real per-room-type rent in MongoDB after presenting a schema **migration plan** for approval before changing DB schemas.
5. **Cleanup Approval Rule:** All deletion candidates (Section 6) require explicit user review & approval before any file removal.

### 1.2 Mandated P0 Blockers & Critical Findings
1. **P0 Triad — Middleware, JWT Algorithm Mismatch & Server `JWT_SECRET` (Fix Together):**
   - `frontend/middleware.ts` sits outside `frontend/src/`; Next.js skips it (`npm run build` outputs zero Middleware, `GET /admin` returns `HTTP 200` SSR shell).
   - `frontend/src/auth/jwt.ts` enforces `algorithms: ['HS256']` and throws if `JWT_SECRET` is unset (`frontend/.env` uses stale `COOKIE_SECRET` instead of `JWT_SECRET`).
   - `backend/.../JwtService.java` signs with `.signWith(getSigningKey())` (**HS512** for the 64-byte `backend/.env` secret). Also `OwnerLoginForm` / `AdminLoginForm` bypass `/api/auth/owner/login` and `/api/auth/admin/login`, while `backend/.env` sets `COOKIE_DOMAIN=.studentpg.in` (breaking localhost cookies).
2. **P0 — Backend Public Visibility Enforcement & KYC Workflow Alignment:**
   - `StudentService.java` (`getApprovedPGs`, `searchNearbyPGs`, `getPGDetails`, `searchByCity`, `filterByGender`, `filterByRent`, `getSearchSuggestions`, `filterPGs`) and `SearchService.java` (`search`) only check `approvalStatus == APPROVED`; none check owning `Owner.verificationStatus == VERIFIED && active`. `AdminService` verification approval/rejection lacks `@CacheEvict`. Meanwhile, `PGService.addPG` (`125-127`) and `add-pg/page.tsx` (`233`) currently block pre-KYC PG submission, contrary to the confirmed flow.
3. **P0 — Fake Room Pricing (`PGDetailsView.tsx:201-218`):**
   - Displays synthetic `1.25x` (Single), `1.0x` (Double), `0.82x` (Triple) pricing instead of actual DB per-room rents. Requires schema migration plan prior to DB update.
4. **Startup Crash & Connection Blockers (`backend/.env` & `ContactController`):**
   - `backend/.env` lacks `CAPTCHA_SECRET`, crashing `app.jar` boot (`PlaceholderResolutionException`).
   - `ContactController.@PostConstruct` executes two blocking MongoDB index commands at boot (~60s hang when Mongo is unreachable).
5. **High-Impact Contract Bugs Across Admin, Owner & Support Flows:**
   - Admin PG table (`AdminController.java:52` returns `Page<PG>`, while `adminApi.ts` / `admin/page.tsx:44` expects `PG[]`), hardcoded admin dashboard metrics (`12%`/`8%`/`15%`/`5 new today` in `AdminDashboardView.tsx`, `?? 12` / `?? 5` / `1243` in `admin/page.tsx`), `AdminLogoutButton.tsx:35` redirecting to `/owner/login`, `PGService.addPG`/`updatePG` returning validation errors inside HTTP `201`/`200`, `OwnerService` case-sensitive `findByEmail()` & unsafe email-change without `tokenVersion` revocation, `/api/owner/settings` omitting required `email` & `whatsappNumber`, `/api/owner/profile-image` sending JSON to a multipart Spring endpoint, orphaned Cloudinary images on PG delete/update, and `SupportContactCard` faking submission locally.

---

## 2. System Architecture & Tech Stack

### 2.1 Verified Technology Stack

| Layer | Technology & Version | Source Evidence |
| :--- | :--- | :--- |
| **Frontend Framework** | Next.js `^15.5.24` (resolved `15.5.29`, App Router) | `frontend/package.json`, `next build` |
| **UI Library & Styling** | React `19.1.0`, Tailwind CSS `^3.4.16`, Lucide React `^0.469.0` | `frontend/package.json` |
| **Language** | TypeScript `^5.7.3` (`strict: true`) | `frontend/tsconfig.json`, `frontend/package.json` |
| **State & Data Fetching** | Redux Toolkit `^2.2.0` (RTK Query), custom server `backendClient` | `frontend/src/api/baseApi.ts`, `backendClient.ts` |
| **Forms & Validation** | React Hook Form `^7.50.0`, Zod `^3.24.0`, `@hookform/resolvers` `^3.9.1` | `frontend/package.json` |
| **Frontend Auth / Mail** | `jose` `^6.2.4`, `nodemailer` `^10.6.1` | `frontend/package.json`, `frontend/src/lib/mail.ts` |
| **Frontend Testing & Lint** | Vitest `^2.1.4` (`v2.1.9` installed), ESLint `^9.16.0` | `frontend/package.json`, `eslint.config.mjs` |
| **Backend Framework** | Spring Boot `3.5.14`, Java `17` target (JDK `21` build/runtime) | `backend/pom.xml`, `backend/Dockerfile` |
| **Backend Security & JWT** | Spring Security `6.x`, BCrypt (`12`), JJWT `0.12.6` | `SecurityConfig.java`, `JwtService.java`, `backend/pom.xml` |
| **Database** | MongoDB (Spring Data MongoDB) | `backend/pom.xml`, `MongoConfig.java` |
| **Caching & Rate Limiting** | Caffeine (in-memory caches + `AuthRateLimitingFilter`) + MongoDB TTL buckets (`ContactController`) | `CacheConfig.java`, `AuthRateLimitingFilter.java`, `ContactController.java` |
| **Media & Email Services** | Cloudinary (`cloudinary-http44:1.39.0`), Brevo SMTP / REST API (`spring-boot-starter-mail`) | `backend/pom.xml`, `application.properties` |
| **API Documentation** | SpringDoc OpenAPI `2.8.0` (disabled by default via `SWAGGER_ENABLED:false`) | `backend/pom.xml`, `application.properties` |
| **Backend Testing** | JUnit 5, Mockito, Spring Boot Test (`@WebMvcTest`, `@DataMongoTest`) | `backend/src/test/java/...` |
| **Containers, Proxy & CI** | Multi-stage Dockerfiles, Nginx Alpine, Docker Compose `v3.8`, GitHub Actions | `docker-compose.yml`, `backend/nginx.conf`, `.github/workflows/ci.yml` |

### 2.2 Repository Structure & Workspace Hygiene Observations

```text
D:\My-Project-Best-PG\
├── .env.example                     # Root backend env template
├── .github/workflows/ci.yml         # Backend (JDK 21 + Mongo 7) & Frontend (Node 20) CI
├── docker-compose.yml               # 3 services: backend, frontend, nginx
├── package.json / package-lock.json # STRAY root Node deps (jose, nodemailer, recharts)
├── README.md / ROADMAP.md           # Project docs (README lists localhost:5173 Vite port)
├── QA_AUDIT_REPORT.md / report.doc  # Existing audit/report artifacts
├── SECURITY_FIXES_REPORT.md         # Existing security fix notes
├── docs/                            # Security, performance, and previous QA docs
├── memories/session/                # Stale auth notes contradicting current code
├── tests/load/                      # k6 load-test scripts (smoke, baseline, intermediate, concurrency, soak)
├── backend/
│   ├── src/main/java/com/studentpg/ # Modular monolith (auth, owner, pg, admin, student, search, notification, app, security, infrastructure, common)
│   ├── src/main/resources/application.properties
│   ├── src/test/java/...            # 18 Java test files + application-test.properties
│   ├── Dockerfile & nginx.conf      # Container image + HTTPS reverse proxy config
│   ├── cp.txt & META-INF/           # STRAY artifacts in backend/ root; stray .class files in src/main/java/
│   └── .env                         # Present locally (NOT tracked secrets; missing CAPTCHA_SECRET)
└── frontend/
    ├── src/app/                     # Next.js 15 App Router pages & /api/* route handlers (49 built routes)
    ├── src/api/                     # baseApi (RTK Query), backendClient (SSR/Route Handler fetch), endpoints.ts
    ├── src/features/                # auth, owner-dashboard, admin-dashboard, pg-listing, notification, support
    ├── src/components/              # UI, layout, home, pg, owner, admin, areas, notifications
    ├── src/auth/                    # cookies.ts, jwt.ts, permissions.ts
    ├── middleware.ts                # MISPLACED outside src/ -> ignored by Next.js build/runtime
    ├── tests/                       # 6 Vitest suites (36 unit/route tests)
    └── .env & .env.example          # .env missing JWT_SECRET & uses legacy COOKIE_SECRET
```

### 2.3 Authentication, Session & Request Architecture

There are **two competing auth/request paths** wired simultaneously in the frontend:

1. **Client-Side RTK Query Direct Path (`baseApi.ts`):**
   - `baseApi` configures `fetchBaseQuery({ baseUrl: BACKEND_API_URL, credentials: 'include' })` (`http://localhost:8080` by default).
   - `authApi.ts`, `pgApi.ts`, `adminApi.ts`, `ownerApi.ts`, and `notificationApi.ts` hit `${BACKEND_API_URL}/api/...` directly from the browser (except when relative endpoints are passed to `fetch()` directly in components).
   - `useLoginMutation` sends `POST /api/auth/login` directly to Spring Boot (`AuthController`), returning `{ message, email, role }` and setting an `HttpOnly` cookie named `access_token`.
2. **Next.js Route Handler Proxy Path (`src/app/api/**` + `backendClient.ts`):**
   - Several pages (`owner/dashboard`, `owner/add-pg`, `owner/edit-pg/[id]`, `owner/settings`, `pg/[id]`, `search`, `/`) use either `backendClient` server-side or relative `fetch('/api/...')` calls.
   - Separate Next.js login routes exist at `/api/auth/owner/login` and `/api/auth/admin/login` (which validate role strictly and call `setAuthCookie`), **but neither `OwnerLoginForm` nor `AdminLoginForm` calls them**.
   - `frontend/src/hooks/useAuth.ts` duplicates `authApi` definitions instead of exporting a lightweight React auth hook.

### 2.4 Backend API Surface Summary (`SecurityConfig.java` + Controllers)

| Path Prefix / Endpoint | Access Control (`SecurityConfig`) | Controller |
| :--- | :--- | :--- |
| `/actuator/health`, `/actuator/health/**` | `permitAll` | Spring Actuator |
| `/swagger-ui/**`, `/v3/api-docs/**` | `permitAll` (disabled unless `SWAGGER_ENABLED=true`) | SpringDoc OpenAPI |
| `POST /api/auth/login`, `POST /api/auth/logout`, `GET /api/auth/session` | `permitAll` (rate-limited on `/login`) | `AuthController` |
| `POST /api/owners/register`, `verify-registration`, `resend-registration-otp`, `forgot-password`, `reset-password`, `send-otp`, `request-otp` | `permitAll` (rate-limited by `AuthRateLimitingFilter`) | `OwnerController` |
| `GET /api/public/captcha`, `POST /api/contact`, `POST /api/report-issue` | `permitAll` (CAPTCHA + MongoDB atomic IP rate limit) | `ContactController` |
| `/api/public/pg/{id}`, `/api/public/pg/nearby` | `permitAll` | `PublicPGController` |
| `/api/student/pgs/**` (list, detail, search, filter, suggestions) | `permitAll` | `StudentController` |
| `/api/search?q=...` | `permitAll` | `SearchController` |
| `/api/owner/pgs/**` (PG CRUD, image upload/delete/replace, unassigned cleanup) | `hasRole("OWNER")` | `PGController` |
| `/api/owners/profile`, `change-password`, `profile-image`, `verification` | `hasRole("OWNER")` | `OwnerController` |
| `/api/notifications/**` (list, unread-count, `PATCH /{id}/read`, `DELETE /{id}`) | `hasRole("OWNER")` | `NotificationController` |
| `/api/admin/pgs/**` (list, stats, dashboard-overview, pending, approve, reject, delete, suggestions) | `hasRole("ADMIN")` | `AdminController` |
| `/api/admin/owner-verifications/**` (list, document fetch, approve, reject, `migrate-legacy`) | `hasRole("ADMIN")` | `OwnerVerificationAdminController` |

### 2.5 Frontend App Router Pages (49 Compiled Build Entries)

- **Public Pages:** `/`, `/search`, `/filter`, `/pg/[id]`, `/areas`, `/about`, `/how-it-works`, `/support`, `/contact`, `/report-issue`, `/privacy-policy`, `/terms-of-owner`
- **Auth Pages:** `/owner/login`, `/owner/register`, `/owner/forgot-password`, `/admin/login`, `/auth/login` (redirects to `/owner/login`)
- **Owner Portal:** `/owner/dashboard`, `/owner/add-pg`, `/owner/edit-pg/[id]`, `/owner/profile`, `/owner/settings`
- **Admin Portal:** `/admin`
- **Next.js API Handlers (`/api/*`):** 24 route handlers under `src/app/api/` (note duplicate admin endpoints under `/api/admin/[id]/*` vs `/api/admin/pgs/[id]/*`, and missing `DELETE /api/notifications/[id]` route handler despite `notificationApi` calling it).

---

## 3. Feature Inventory & Verification Matrix

Status definitions:
- **WORKING:** Verified running locally or verified cleanly across code + tests in Phase 0.
- **BROKEN:** Concrete bug or mismatch proven in code or observed failure during Phase 0 execution.
- **INCOMPLETE:** Partially implemented, stubbed UI, fake client-only action, or unhooked flow.
- **NOT VERIFIED:** Code compiles/looks wired, but live execution requires MongoDB/Cloudinary/Brevo runtime verification in Phase 2.

| Domain | Feature | Status | Evidence & Notes |
| :--- | :--- | :--- | :--- |
| **Platform** | Frontend Production Build & SSR Render (`/` & `/api/auth/session`) | **WORKING** | `npm run build` (49/49 routes), `next start` served `GET /` (`200`), `GET /api/auth/session` (`200`, unauthenticated JSON). |
| **Platform** | Backend Startup with Local `backend/.env` | **BROKEN** | `CAPTCHA_SECRET` is omitted from `backend/.env`, causing `PlaceholderResolutionException` crash on boot (`java -jar`). Also blocks ~60s on two TTL index calls when MongoDB is unreachable (`ContactController.java:78-100`). |
| **Security** | Next.js Edge Route Protection (`middleware.ts`) | **BROKEN** | `frontend/middleware.ts` is outside `src/`; omitted from `next build`; live `GET /admin` returned `HTTP 200` SSR loading shell instead of redirecting. Even if moved into `src/`, `frontend/.env` lacks `JWT_SECRET` and `jwt.ts:51` locks `HS256` against backend `HS512`. |
| **Security** | Auth Endpoint Rate Limiting & Contact CAPTCHA/Atomicity | **WORKING (Unit)** | `AuthRateLimitingFilterTest` (7 passed) and `ContactControllerCaptchaTest` (4 passed) pass. MongoDB-backed `ContactControllerAtomicityTest` (`@DataMongoTest`) errored (3 errors) due to no local MongoDB server. |
| **Public** | Homepage (`/`) & Locality Hubs (`/areas`) | **WORKING (Empty DB Unverified)** | `/` renders hero, promo strips, areas (`popularAreas.ts`), empty state when backend unreachable (`LiveFeaturedPGs.tsx`). Static assets/links unverified visually against live MongoDB listings. |
| **Public** | Search, Filter & Sort (`/search`, `/filter`) | **BROKEN (AuthZ Gate) / INCOMPLETE** | `StudentService.java` & `SearchService.java` filter ONLY `approvalStatus == APPROVED` without verifying owner `verificationStatus == VERIFIED && active`, allowing unverified owners' PGs into public results if approved. **Saved/Wishlist** links (`BottomNav.tsx:41`, `MobileNavDrawer.tsx:117` -> `/search?saved=true`) are ignored by `search/page.tsx`. Saved heart state (`PGCard.tsx:18`) is ephemeral memory; `PGDetailsView` uses `localStorage`. |
| **Public** | PG Detail Page (`/pg/[id]`) | **BROKEN (P0 Fake Pricing & AuthZ Gate)** | Server-rendered page with JSON-LD SEO (`(public)/pg/[id]/page.tsx`). Backend `StudentService.getPGDetails` fails to check `owner.verificationStatus == VERIFIED`; `PGDetailsView.tsx:183` hardcodes `"24x7 Security"` as `listing.powerBackup \|\| true`, and `lines 201-218` synthesize artificial pricing (`1.25x` / `0.82x` rent). `PGCard.tsx:103` shows `1/0` and opens an empty modal when `images` is empty. |
| **Public** | Contact Us (`/contact`) & Report Issue (`/report-issue`) | **INCOMPLETE / UNVERIFIED** | Frontend pages bypass Next.js `/api/contact` & `/api/report-issue` (`nodemailer`) and target `BACKEND_API_URL` (`ContactController`) directly. Duplicate unused Next.js mail routes pass mocked Vitest (`mailRoutes.test.ts`). Live CAPTCHA + Brevo email delivery **NOT VERIFIED**. |
| **Public** | Help Center Direct Ticket (`SupportContactCard` on `/support`) | **BROKEN (Fake Stub)** | `frontend/src/features/support/components/SupportContactCard.tsx:9-12`: `handleSupportTicketSubmit` only calls `e.preventDefault(); setSubmitted(true);`—no API call, email, or DB write. |
| **Auth** | Owner Registration, OTP Verification & Resend | **BROKEN (Case Sensitivity) / NOT VERIFIED (Live)** | Backend email-OTP flow implemented (`OwnerService.java`); `OwnerRegistrationAndOtpRegressionTest` passes with mocks. However, `OwnerService.java` uses case-sensitive `findByEmail()` (`101, 139, 205, 251, 429, 509, 614`) mismatching `findByEmailIgnoreCase()` in `AuthService` / `PGService` / `CustomUserDetailsService`, and `updateMyProfile` (`442`) permits email change without resetting `emailVerified` or bumping `tokenVersion`. Live Brevo SMTP/API dispatch **NOT VERIFIED**. |
| **Auth** | Owner & Admin Login / Logout / Session | **BROKEN (Local Config, Cookie & Contract)** | `OwnerLoginForm` & `AdminLoginForm` post directly to `BACKEND_API_URL` bypassing Next.js `/api/auth/owner/login` and `/api/auth/admin/login` role-enforcing proxy routes. Also those Next routes split `set-cookie` on `','` (unsafe with `Expires` dates) and emit conflicting duplicate `set-cookie` headers alongside `setAuthCookie`. Local cookies fail due to `COOKIE_DOMAIN=.studentpg.in` in `backend/.env` and `SameSite=None`/`Secure` mismatch. `AdminLogoutButton.tsx:35` redirects admins to `/owner/login` instead of `/admin/login`. `(auth)/owner/login/page.tsx:73-75` displays unverified claims (`50K+`, `10K+`). |
| **Auth** | Forgot / Reset Password (`/owner/forgot-password`) | **NOT VERIFIED (Live)** | Frontend posts to `/api/auth/owner/forgot-password` & `/api/auth/owner/reset-password`; backend `OwnerService` handles OTP. Note duplicate `sendOtp`/`requestOtp` methods on `OwnerController`. Live Brevo delivery & token invalidation **NOT VERIFIED**. |
| **Owner** | Owner Dashboard (`/owner/dashboard`) & Delete PG | **BROKEN (Cloudinary Orphan) / NOT VERIFIED (Live)** | Fetches via relative `/api/owner/pgs`. `PGService.deletePG` (`764`) and `AdminService.deletePG` (`873`) delete MongoDB documents **without deleting PG images from Cloudinary**. `OwnerHeader.tsx:118-122` shows `"Pending Verification"` even when status is `NOT_VERIFIED` or `REJECTED`. `alert()` used on delete failure (`dashboard/page.tsx:67,71`). |
| **Owner** | Add PG Wizard (`/owner/add-pg`) | **BROKEN** | Multiple defects: (1) Only Step 4 validates input (`nextStep()` allows skipping mandatory Steps 1, 2, 3, 5); (2) `PGService.addPG` (`PGService.java:112, 159`) returns validation/image-count error strings inside **HTTP `201 Created`** (`PGController.java:54-55`) instead of throwing HTTP `400`; (3) Both `PGService.addPG` (`125-127`) and `add-pg/page.tsx` (`233`) currently block unverified-KYC owners from creating `PENDING` PGs (contradicting resolved business rule). |
| **Owner** | Edit PG (`/owner/edit-pg/[id]`) | **BROKEN (Contract & Defaults)** | `initialForm.roomType` defaults to `'Single Sharing'` (`123`) instead of canonical `'SINGLE'`; skips per-step validation (`nextStep()` `372-378`); `/api/owner/pgs/[id]` (`PUT`) & `images` routes type backend `MessageResponse` objects as `string` (double-nested JSON); `PGService.updatePG` (`240, 307`) embeds validation errors inside HTTP `200 OK` and leaves replaced/removed Cloudinary images orphaned. |
| **Owner** | Owner Settings (`/owner/settings`), Profile (`/owner/profile`) & Avatar Upload | **BROKEN (`settings`, `profile-image`, `email` edit)** | `owner/settings/page.tsx:73-77` sends `PUT /api/owner/profile` with only `{ name, phone }`, failing backend `@NotBlank` validation on `email` and `whatsappNumber` (`UpdateOwnerProfileRequest.java:18-35`). `api/owner/profile-image/route.ts` sends JSON `{ publicId, url }` to Spring Boot `OwnerController.java:194-199`, which consumes `MULTIPART_FORM_DATA_VALUE` (`MultipartFile`). `owner/profile/page.tsx:563` lets owner edit `email` without invalidating JWT / verifying new email. |
| **Owner** | Owner KYC Verification Modal & Submission | **NOT VERIFIED (Live)** | `OwnerVerificationModal` submits multipart `verification` + `document` to `/api/owners/verification`; `OwnerVerificationSecurityRegressionTest` passes unit checks. Needs live Cloudinary authenticated-upload check. |
| **Owner** | Notification Bell (`NotificationBell.tsx`) | **BROKEN (Delete & Admin Static Bell)** | `NotificationBell` calls `useDeleteNotificationMutation` -> `BACKEND_ENDPOINTS.NOTIFICATIONS.DELETE(id)` directly, and **no Next.js proxy route exists** for `DELETE /api/notifications/[id]`. Admin Header renders a static `<Bell>` with hardcoded default badge (`?? 5`) and no notification panel. |
| **Admin** | Admin Dashboard Overview (`/admin`) | **BROKEN** | Multiple defects: (1) `adminApi.ts` types `allPgs` as `PG[]` and `admin/page.tsx:44` runs `Array.isArray(allPgs)`, whereas `AdminController.java:52` returns Spring `Page<PG>` (`{ content: [...] }`), causing the PG Listings / Approvals table to always render empty; (2) `AdminDashboardView.tsx:197,216,235,254` displays **hardcoded fake growth badges** (`12%`, `8%`, `15%`, `5 new today`); (3) Time-range dropdown (`288-307`) mutates local label only; (4) `admin/page.tsx:38-39` falls back to `?? 12` pending approvals and `?? 5` unread notifications; (5) Layout uses invalid Tailwind classes `lg:col-span-7.5` / `lg:col-span-4.5` (`AdminDashboardView.tsx:393,519`); (6) `AdminService.getDashboardOverview` executes N+1 `ownerRepository.findById` queries across `pgRepository.findAll()`; (7) `"View"` opens public `/pg/{id}` (`483`), which 404s for `PENDING` PGs. |
| **Admin** | Admin PG Moderation (Approve / Reject / Delete) | **BROKEN (UI Table) / PARTIAL (Backend)** | Overview pending cards have `Approve` only (no inline Reject), while full moderation tabs (`PG Listings`, `Approvals`) render empty due to `Page<PG>` vs `PG[]` mismatch above. `AdminService` public visibility check misses `owner.verificationStatus` cache eviction when KYC is revoked/rejected. Duplicate unused Next.js routes exist at `/api/admin/[id]/*` alongside `/api/admin/pgs/[id]/*`. |
| **Admin** | Admin Owner KYC Queue | **NOT VERIFIED (Live)** | `OwnerVerificationQueue.tsx` + `OwnerVerificationAdminController.java` implemented; `OwnerVerificationAdminControllerTest` (6 tests) passes with mocks. |
| **Admin** | Admin Sidebar Views (`Students`, `Reports`, `Enquiries`, `Users`, `Settings`) | **INCOMPLETE (Placeholders)** | `frontend/src/app/admin/page.tsx:173-286`: All 5 sections are static placeholder cards with hardcoded student fallback copy (`1243`) and a `"Return to Dashboard"` button. |
| **Admin** | Refresh Token Rotation / Session Revocation | **INCOMPLETE** | Earlier audit noted incomplete refresh token support; backend supports `tokenVersion` revocation on password reset (`JwtService.java`), while `JWT_ACCESS_EXPIRATION` / refresh flow is commented out in `application.properties:15-16`. |

---

## 4. Phase 0 Build, Test, Audit & Startup Results (Real Command Output)

All commands below were executed on `2026-12-24` in Phase 0. Backend tests and startup probes explicitly overrode `MONGO_URI` in the process environment (`mongodb://127.0.0.1:27017/studentpg_audit_test`) so production MongoDB Atlas data was **never touched**. (`git checkout -- frontend/tsconfig.tsbuildinfo` restored build-touched cache after running.)

### 4.1 Frontend Verification (`D:\My-Project-Best-PG\frontend`)

| Check | Command | Exit Code | Observed Result |
| :--- | :--- | :---: | :--- |
| **Dependency Install** | `npm ci` | `0` | Added 459 packages (37s); reported `16 vulnerabilities` total across tree. |
| **Linter** | `npm run lint` (`eslint src tests middleware.ts`) | `0` | Passed cleanly with zero errors/warnings printed. |
| **Type Check** | `npx tsc --noEmit` | `0` | Passed cleanly with zero TypeScript errors. |
| **Unit & Route Tests** | `npm test` (`vitest run`) | `0` | **6 test files passed, 36 tests passed** (`cookies.test.ts` 2, `ownerRegistrationRegression.test.ts` 7, `example.test.tsx` 1, `mailRoutes.test.ts` 10, `authRequestValidation.test.ts` 11, `ratingsRemovalRegression.test.tsx` 5). Duration `3.18s`. |
| **Production Build** | `npm run build` | `0` | Compiled & generated **49/49 routes**. No `ƒ Middleware` entry generated (confirming `frontend/middleware.ts` is ignored). |
| **Prod Dependency Audit** | `npm audit --omit=dev` | `1` | **4 production vulnerabilities** (2 moderate, 2 high): `postcss <=8.5.22` (high, nested in `next`), `semver 7.0.0 - 7.8.5` (moderate, `npm audit fix` available), `zod <4.6.6` (high). |
| **Local Server Smoke** | `npm run start` (`http://127.0.0.1:3000`) | `0` | `GET /` -> `200` (`78983` bytes); `GET /api/auth/session` -> `200` (`{"isAuthenticated":false,"user":null,"profile":null}`); `GET /admin` (`MaximumRedirection 0`) -> `200` (no server redirect). |

### 4.2 Backend Verification (`D:\My-Project-Best-PG\backend`)

| Check | Command | Exit Code | Observed Result |
| :--- | :--- | :---: | :--- |
| **Package Build** | `.\mvnw.cmd clean package -DskipTests` | `0` | Compiled 83 main + 18 test `.java` files, packaged `target/backend-0.0.1-SNAPSHOT.jar` (`17.924s`). Warnings: deprecated `permissionsPolicy` (`SecurityConfig.java:49`), `@MockBean` deprecation in controller tests, unchecked ops (`CloudinaryService.java`). |
| **Test Suite (Safe Override)** | `$env:MONGO_URI="mongodb://127.0.0.1:27017/studentpg_audit_test"; .\mvnw.cmd test` | `1` | **86 tests run: 83 passed, 0 failures, 3 errors, 0 skipped.** All 3 errors occurred in `ContactControllerAtomicityTest` (`setup:47`) due to `Connection refused: 127.0.0.1:27017` (no local MongoDB installed). All unit/Mockito/`@WebMvcTest` suites passed (83/83). |
| **Test Suite (Phase 1 Guarded Run, No Shell Override)** | `.\mvnw.cmd test` *(with `backend/.env` present & unmasked)* | `1` | **88 tests run: 85 passed, 0 failures, 3 errors, 0 skipped.** `DotenvPropertySource` loaded `src/test/resources/.env.test.nonexistent` (bypassing `backend/.env`); `TestMongoSafetyGuardTest` passed (`2/2`); `ContactControllerAtomicityTest` (`3` errors) failed strictly against `127.0.0.1:27017` (`Connection refused`) because Docker Desktop daemon requires elevated/GUI start by user — **proving zero connection to live Atlas MongoDB.** `MAIN_DOTENV_PROPS=False`. |
| **Boot Probe 1 (Default Env)** | `java -jar target/backend-0.0.1-SNAPSHOT.jar --server.port=18080` *(safe local `MONGO_URI` override)* | Crashed | Failed immediately with `PlaceholderResolutionException: Could not resolve placeholder 'CAPTCHA_SECRET' in value "${CAPTCHA_SECRET}" <-- "${app.captcha.secret}"` (`backend/.env` lacks `CAPTCHA_SECRET`). |
| **Boot Probe 2 (With `CAPTCHA_SECRET`)** | Same + `$env:CAPTCHA_SECRET="dummy-..."` on `--server.port=18081` | Started | Tomcat started on port `18081` after `66.758s` (delayed by two 30s MongoDB connection timeouts in `ContactController` TTL index setup on `captcha_tokens` and `request_rate_limits`). |

### 4.3 Live-Database Test Safeguard Implemented (Phase 1)
To guarantee tests can **never** connect to any live/production database even when `backend/.env` or global shell variables exist:
1. `backend/src/test/resources/.env.properties` redirects `spring-dotenv` to a non-existent dummy file during tests (`MAIN_DOTENV_PROPS=False` confirms main JAR excludes it).
2. `backend/src/test/resources/application-test.properties` hardcodes `spring.data.mongodb.uri=mongodb://127.0.0.1:27017/studentpg_test` (no `${MONGO_URI}` live fallback).
3. `backend/pom.xml` configures `maven-surefire-plugin` with loopback `MONGO_URI` and `-Dspring.profiles.active=test`.
4. `TestMongoSafetyEnvironmentPostProcessor` (registered in `backend/src/test/resources/META-INF/spring.factories`) fails fast on any `mongodb+srv://`, `.mongodb.net`, or non-loopback MongoDB host; verified by `TestMongoSafetyGuardTest` (`2/2` passed).

### 4.4 Git History Secret Scan (Redacted — Zero Values Printed)
Full `git log --all` inspection established:
- **Tracked `.env` / `.key` / `.pem` files:** **None** (excluding `.env.example`, `frontend/.env.example`, `backend/src/main/resources/application.properties`, `backend/src/test/resources/application*.properties`, and historical `node_modules/`).
- **Historical Credential Leaks in `backend/src/main/resources/application.properties`:**
  - Commits `190f1b4` & `24f8ba2` committed a literal `spring.data.mongodb.uri` (`mongodb+srv://...***MASKED***`), removed in `bcb6a26` (`${MONGO_URI}`).
  - Commits `685958e` through pre-`b46f5bb` contained a fallback literal for `app.captcha.secret`, removed in `b46f5bb`.
- **Mandatory Security Action:** Any MongoDB Atlas credentials and prior `CAPTCHA_SECRET` present in git history MUST be treated as compromised and rotated before production launch.

### 4.5 Infrastructure Status (`Docker` & Containers)

- Docker CLI (`29.9.3`) and Docker Compose (`v5.7.1`) are installed on Windows, but `com.docker.service` is `Stopped` (`Manual`) and cannot be started from a non-elevated shell (`Access denied` / GUI Docker Desktop startup needed by user to run `mongo:7` locally).
- Configuration discrepancies observed in container/proxy files:
  - `docker-compose.yml:47-51` passes `NEXT_PUBLIC_API_URL`, `BACKEND_INTERNAL_URL`, `NEXT_PUBLIC_APP_URL` to `frontend`, but **does NOT pass `JWT_SECRET`** (required by `frontend/src/auth/jwt.ts`!).
  - `backend/Dockerfile:4,20,35` uses JDK/JRE `21` (`pom.xml` specifies Java `17`) and sets `SPRING_PROFILES_ACTIVE=prod` when no `application-prod.properties` exists.
  - `backend/nginx.conf:46` hardcodes `connect-src 'self' https://studentpg-backend.onrender.com;` and requires Let's Encrypt certs mounted at `/etc/letsencrypt/live/studentpg.in/` (production topology is now Vercel + Render `api.studentpg.in`).

---

## 5. How to Run Locally (Safely)

> **Test Isolation Status:** Backend tests are hard-locked against live DB connections (`backend/src/test/resources/.env.properties`, hardcoded `mongodb://127.0.0.1:27017/studentpg_test` in `application-test.properties`, Surefire `pom.xml`, and `TestMongoSafetyEnvironmentPostProcessor`). To pass the remaining `@DataMongoTest` suite (`ContactControllerAtomicityTest`), start Docker Desktop GUI (or `Start-Service com.docker.service` as Admin) and run `docker run -d --name studentpg-test-mongo -p 27017:27017 mongo:7`.

### 5.1 Prerequisites

- **Java JDK 21** (or 17+), **Maven Wrapper** (`backend/mvnw.cmd` or `./mvnw`)
- **Node.js 20+** and **npm** (note: on this Windows machine, ensure `C:\Program Files\nodejs` is on `PATH`)
- **Local MongoDB 7** (`mongodb://localhost:27017/studentpg_dev`) **or Docker Desktop** (recommended, since `mongod` is not installed locally)

### 5.2 Missing / Misconfigured Env Keys Needed Locally

- **`backend/.env`** (must NOT commit real values):
  - Add `CAPTCHA_SECRET=<random-secret-at-least-32-chars>` (currently missing -> blocks startup).
  - For local HTTP (`http://localhost:3000` <-> `http://localhost:8080`), set `COOKIE_DOMAIN=` (empty, NOT `.studentpg.in`), `COOKIE_SECURE=false`, `COOKIE_SAME_SITE=Lax`, and point `MONGO_URI` to a dev/local MongoDB instance.
- **`frontend/.env`**:
  - Add `JWT_SECRET=<exact-same-secret-as-backend>` (currently missing; legacy `COOKIE_SECRET` is ignored by `src/auth/jwt.ts`).
  - Set `NEXT_PUBLIC_API_URL=http://localhost:8080` and `BACKEND_INTERNAL_URL=http://localhost:8080`.

### 5.3 Local Commands (PowerShell)

**Frontend:**
```powershell
cd D:\My-Project-Best-PG\frontend
npm ci
npm run dev        # Runs on http://localhost:3000
npm test           # Vitest unit/route suite
npm run lint && npx tsc --noEmit && npm run build
```

**Backend (with safe dev/local DB override):**
```powershell
cd D:\My-Project-Best-PG\backend
$env:MONGO_URI = "mongodb://localhost:27017/studentpg_dev"
$env:CAPTCHA_SECRET = "local-dev-captcha-secret-change-me"
$env:COOKIE_DOMAIN = ""
$env:COOKIE_SECURE = "false"
$env:COOKIE_SAME_SITE = "Lax"

.\mvnw.cmd test
.\mvnw.cmd spring-boot:run   # Runs on http://localhost:8080
```

**Containerized Stack (Not Verified in Phase 0):**
```powershell
# Supply required root .env variables (MONGO_URI, JWT_SECRET, CAPTCHA_SECRET, CLOUDINARY_*, ADMIN_*, TLS certs)
docker compose up --build
```

---

## 6. Pending Cleanups & Candidate Deletions (Awaiting Founder Approval — Nothing Deleted Yet)

Per Hard Rule 3, NO files have been deleted yet. Review and approve individually before Phase 4 cleanup:

| Candidate File / Path | Reason for Removal / Cleanup |
| :--- | :--- |
| `backend/src/main/java/com/studentpg/modules/app/controller/ContactController*.class` (4 files) | Stale compiled Java `.class` artifacts accidentally committed inside source folder `src/main/java/`. |
| `backend/src/main/java/com/studentpg/security/config/SecurityConfig.class` | Stale compiled Java `.class` artifact accidentally committed inside `src/main/java/`. |
| `backend/cp.txt` | Hardcoded Windows classpath text artifact (`C:\Users\NIKHIL SINGH\.m2\...`) left in backend root. |
| `backend/META-INF/spring.factories` | Stray top-level metadata file duplicating internal `spring-dotenv` jar metadata outside `src/main/resources`. |
| `package.json`, `package-lock.json` (and root `node_modules/` if present) | Stray Node dependency manifest at repo root (`jose`, `nodemailer`, `recharts`) duplicating `frontend/package.json`. |
| `memories/session/auth-dependency-map.md` | Outdated AI session memory referencing wrong cookie name (`studentpg_session`) and nonexistent `/api/admin/auth/*` routes. |
| `frontend/src/hooks/useAuth.ts` | Unused duplicate of `frontend/src/features/auth/api/authApi.ts`. |
| `frontend/src/app/auth/login/page.tsx` | Unused redirect stub superseded by `/owner/login` and `/admin/login`. |
| `frontend/src/app/api/admin/[id]/route.ts`, `frontend/src/app/api/admin/[id]/approve/route.ts` | Redundant broken proxy routes duplicating `frontend/src/app/api/admin/pgs/[id]/*` (type-mismatch `<string>` vs `MessageResponse`). |
| `report.doc`, `QA_AUDIT_REPORT.md`, `SECURITY_FIXES_REPORT.md`, `docs/qa/*`, `docs/performance/*`, `docs/security/*` | Legacy overlapping audit/report docs containing outdated claims; can be deleted or archived once superseded by `docs/PROJECT_AUDIT.md`, `docs/BUGS.md`, and `docs/RELEASE_REPORT.md`. |
| Duplicate mail routes: `frontend/src/app/api/contact/route.ts` & `frontend/src/app/api/report-issue/route.ts` | Unused `nodemailer` endpoints bypassed by frontend `/contact` & `/report-issue` pages (which post to Spring Boot `ContactController`). Clarify/remove one side during Phase 3/4. |
