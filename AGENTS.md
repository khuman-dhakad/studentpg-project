# StudentPG Bhopal — Project Engineering & Operations Rules (`AGENTS.md`)

This repository contains the **StudentPG Bhopal** platform (`frontend/` Next.js 15 App Router + `backend/` Spring Boot 3.5 + MongoDB). All coding agents and contributors working in this workspace MUST follow these rules without exception.

---

## 1. Product Scope & Deployment Topology

- **Product v1 City Scope:** **Bhopal only** (`v1`). Keep query structures, area constants, and schemas cleanly extensible so additional cities can be onboarded in future versions without breaking existing slugs or indexes.
- **Production Deployment Split:**
  - **Frontend:** Vercel (`https://studentpg.in` and `https://www.studentpg.in`)
  - **Backend API:** Render (`https://api.studentpg.in`)
  - **Local Development Parity:** `http://localhost:3000` (Next.js) `<->` `http://localhost:8080` (Spring Boot) MUST also work seamlessly with auth cookies, CORS, and SSR session validation.
- **Language Convention:**
  - **User communication (chat updates & questions):** Simple Hindi.
  - **Code, comments, docs, skills, `AGENTS.md`, and git commit messages:** Clear English.

---

## 2. Locked Tech Stack (Non-Negotiable)

Do **not** replace, upgrade across major versions, or introduce competing frameworks without explicit founder approval:

- **Frontend:** Next.js `15.x` (App Router), React `19`, TypeScript (`strict: true`), Tailwind CSS `3.x`, Redux Toolkit / RTK Query, React Hook Form + Zod, `jose`, `nodemailer`, Vitest, ESLint.
- **Backend:** Java `17` target (JDK `21` runtime/container), Spring Boot `3.5.x`, Spring Security, JJWT (`0.12.x`), Spring Data MongoDB, Caffeine Cache, Cloudinary SDK, Brevo SMTP / HTTP API, SpringDoc OpenAPI, JUnit 5 + Mockito.
- **Infra / CI:** Maven Wrapper (`mvnw` / `mvnw.cmd`), `npm`, Docker / Docker Compose, Nginx, GitHub Actions.

Before installing **any** third-party package, skill, or MCP server: state its source, why it is needed, and what access/permissions it requires, then wait for explicit user approval.

---

## 3. Core Business Logic & Authorization Invariants

1. **Owner KYC vs. PG Listing Visibility Rule:**
   - Verified-email owners **can** create and submit PGs (`approvalStatus = PENDING`) **before** KYC completion.
   - A PG listing MUST become publicly visible (public browse, search, filter, nearby, suggestions, PG detail page, featured lists, and sitemap) **ONLY WHEN BOTH** conditions hold:
     - `pg.approvalStatus == APPROVED` **AND**
     - `owner.verificationStatus == VERIFIED` (and `owner.active == true`).
   - Enforce this double gate on the **backend** (`StudentService`, `SearchService`, `PublicPGController`), never only in React UI.
   - Evict relevant Caffeine caches whenever either owner verification status or PG approval status changes.
2. **Real Per-Room Pricing (No Fake Multipliers):**
   - Never fabricate or extrapolate room prices (`1.25x`, `0.82x`, etc.) from a single base rent in UI components.
   - Room-type pricing displayed to students MUST come directly from genuine persisted database values.
3. **Truthful API Status Codes & Real Data Only:**
   - Backend validation/authorization failures MUST return proper HTTP `400`/`401`/`403`/`404`/`409`/`429` responses via `GlobalExceptionHandler` — **never** embed error messages inside HTTP `200`/`201` `MessageResponse(true, ...)`.
   - Never display hardcoded fallback KPIs, fake growth percentages, placeholder cards, or stubbed forms with zero persistence/API dispatch.

---

## 4. Security, Auth, Cookie & Privacy Rules

1. **Next.js Middleware Location:** Edge middleware MUST stay at `frontend/src/middleware.ts` so Next.js (`src/app` layout) compiles and executes it on every protected `/owner/*` and `/admin/*` request (`next build` output must list `ƒ Middleware`).
2. **JWT Alignment (Frontend & Backend Triad):**
   - `frontend/src/auth/jwt.ts` (`jose`) and `backend/.../JwtService.java` MUST match signing algorithm (`HS512` / explicit agreed HS algorithm) and share the same server-side `JWT_SECRET`.
   - `JWT_SECRET` MUST be configured server-side ONLY (never prefixed with `NEXT_PUBLIC_`), present in Vercel/Render/local `.env` (untracked), and required without weak defaults.
3. **Cross-Origin Production + Localhost Cookie & CORS Policy:**
   - Production cross-origin (`studentpg.in` -> `api.studentpg.in`) requires `SameSite=None`, `Secure=true`, `HttpOnly=true`, `Path=/`, and strict `CORS_ALLOWED_ORIGINS` (`https://studentpg.in,https://www.studentpg.in`).
   - Local HTTP development (`localhost:3000` <-> `localhost:8080`) requires `COOKIE_SECURE=false`, `COOKIE_SAME_SITE=Lax`, empty `COOKIE_DOMAIN`, and local origins allowed in `CORS_ALLOWED_ORIGINS`.
   - Always avoid conflicting duplicate `Set-Cookie` headers with mismatched `Domain` or `SameSite` attributes.
4. **Access Control & Data Protection:**
   - Derive `ownerId` exclusively from the verified `SecurityContextHolder` / JWT `Authentication`, never from client request bodies.
   - Owner lookups MUST be case-insensitive (`findByEmailIgnoreCase`). If an owner changes email, invalidate active sessions (`tokenVersion`) and require re-verification.
   - Public API responses MUST sanitize/strip owner KYC data, passwords, internal IDs/emails of approving/rejecting admins, and rejection reasons (`PGPublicResponseMapper`).
   - Admin KYC document streaming MUST remain authenticated server-proxied (`ROLE_ADMIN`) and never emit raw public Cloudinary URLs.
   - Sanitize/escape all user-controlled text in emails (`escapeHtml` + CR/LF header injection checks) and reject MongoDB operator characters in free-text queries (`InputSanitizer`).
5. **Secrets Hygiene:**
   - NEVER commit `.env`, API keys, DB credentials, or tokens.
   - NEVER print or echo real secrets in terminal logs, audit markdown files, tests, or chat replies (always mask, e.g., `***MASKED***`).

---

## 5. Testing & Live-Database Safety Rules ("Zero Live-DB Contact")

1. **Absolute Block on Live Database in Tests:**
   - Tests MUST NEVER connect to MongoDB Atlas (`mongodb+srv://...mongodb.net`) or any non-loopback host, even if `backend/.env` exists locally.
   - `backend/src/test/resources/.env.properties` disables `spring-dotenv` loading of `backend/.env` in tests.
   - `backend/src/test/resources/application-test.properties` hardcodes `spring.data.mongodb.uri=mongodb://127.0.0.1:27017/studentpg_test`.
   - `backend/pom.xml` Surefire forces loopback `MONGO_URI` and `-Dspring.profiles.active=test`.
   - `TestMongoSafetyEnvironmentPostProcessor` (registered via `src/test/resources/META-INF/spring.factories`) fails fast if any test context resolves a `mongodb+srv://` or non-loopback MongoDB host.
2. **Required Local Test DB:** Start local Docker `mongo:7` (`mongodb://127.0.0.1:27017/studentpg_test`) for `@DataMongoTest` integration suites (`ContactControllerAtomicityTest`).
3. **Bug-Fix Workflow (Mandatory):**
   - Reproduce bug (or establish failing test proving root cause).
   - Add automated regression test that fails before the fix.
   - Implement minimal, root-cause fix without weakening/deleting existing tests.
   - Run verification commands (`npm run lint && npx tsc --noEmit && npm test && npm run build` in `frontend/`; `./mvnw test` in `backend/`) and record real exit code + counts.

---

## 6. Schema Migrations, File Deletions & Git Workflow

1. **Ask Before Destructive or Breaking Actions:**
   - **File deletions:** Present the full list of files and reasons, and wait for user approval before removing them.
   - **Database schema changes:** Present the exact collection/field/index **migration plan** (including backfill & rollback) and wait for user approval before editing entities or indexes.
   - **Paid services / breaking API changes:** Ask explicitly before enabling or changing.
2. **Git Branch & Commit Discipline:**
   - Work on a dedicated branch (`fix/...` or `feat/...`), never push or force-rewrite history without explicit user approval.
   - Make **one small, logical commit per fix, feature, or doc update** with clear English commit messages.
3. **Available Repo Skills (`.agents/skills/`):**
   - Read and follow `.agents/skills/bug-hunting/SKILL.md` when diagnosing defects.
   - Read and follow `.agents/skills/security-review/SKILL.md` on auth/API/upload/config reviews.
   - Read and follow `.agents/skills/testing/SKILL.md` before writing or running tests.
   - Read and follow `.agents/skills/ui-browser-qa/SKILL.md` when auditing pages in browser/mobile viewports.
   - Read and follow `.agents/skills/release-checklist/SKILL.md` before production sign-off.
