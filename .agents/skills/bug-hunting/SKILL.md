---
name: bug-hunting
description: Systematic root-cause bug hunting checklist tailored for StudentPG's Next.js 15 App Router frontend and Spring Boot 3.5 + MongoDB backend. Use when investigating functional failures, contract mismatches, state desync, or P0-P3 audit defects.
---

# StudentPG Bug-Hunting Skill

Follow this systematic process whenever hunting or triaging bugs across the **Next.js 15 + RTK Query frontend** and **Spring Boot 3.5 + MongoDB backend**.

## 1. End-to-End Request & Contract Tracing
For every failing user action (login, PG create/edit/delete, KYC submit/review, search/filter, admin moderation, notifications, contact/support):
1. Locate the triggering React component (`src/app/**`, `src/features/**`, `src/components/**`).
2. Identify how it dispatches HTTP calls:
   - **Path A (RTK Query direct to Spring Boot):** `src/api/baseApi.ts` -> `fetchBaseQuery({ baseUrl: BACKEND_API_URL, credentials: 'include' })` -> Spring Boot controller.
   - **Path B (Next.js Route Handler proxy):** `fetch('/api/...')` -> `src/app/api/**/route.ts` -> `backendClient` (`src/api/backendClient.ts`, forwarding `access_token` cookie as `Bearer`) -> Spring Boot controller.
   - **Path C (Next.js Server Component):** `src/app/**/page.tsx` -> `backendClient` -> Spring Boot controller.
3. Verify the exact URL path, HTTP method, request headers (`Content-Type`, cookies, `X-Forwarded-For`), request DTO/Zod schema, HTTP status codes, and response JSON shape on **both sides**.

## 2. StudentPG-Specific Failure Patterns to Check First

### Frontend (Next.js 15 / React 19 / RTK Query)
- **Ignored Root Middleware:** Verify `middleware.ts` lives under `frontend/src/middleware.ts` (NOT `frontend/middleware.ts`), and confirm `next build` emits the `ƒ Middleware` bundle.
- **Spring `Page<T>` vs `T[]` Mismatch:** Spring `Page<T>` endpoints serialize `{ content: [...], totalElements, totalPages, number }`. Ensure callers do not call `Array.isArray(data)` directly on un-unwrapped `Page<T>` responses (`PagedResponse` vs Spring `Page` vs `PG[]`).
- **`Set-Cookie` Header Truncation/Duplication:** Parsing raw `Set-Cookie` headers with `.split(',')` breaks on HTTP `Expires=Fri, 25 Dec ... GMT` timestamps. Sending both `setAuthCookie(...)` and forwarded Spring `Set-Cookie` creates conflicting cookies with differing `Domain`/`SameSite` attributes.
- **Bypassed Validation Wizards:** Multi-step forms (`add-pg`, `edit-pg/[id]`) must validate fields per step before advancing `currentStep`, and must not send placeholder strings (`"Single Sharing"` vs `"SINGLE"`, blank required enum fields) that fail deserialization.
- **Swallowed HTTP Errors (`200`/`201` masking errors):** Check if Next.js routes inspect `data?.success === false` or swallow backend error JSON.
- **Hardcoded Fallback Metrics & Dead UI Handlers:** Grep for hardcoded counts (`1243`, `?? 5`, `12%`, `8%`, `15%`), fake multipliers (`* 1.25`, `* 0.82`), non-persisting `setSubmitted(true)` handlers (`SupportContactCard`), missing links (`href="#"`), or invalid Tailwind classes (`lg:col-span-7.5`).
- **Session vs Logout Stale Cache:** Logout handlers must clear HttpOnly cookies **and** call `baseApi.util.resetApiState()` cleanly; check redirect targets (`/admin/login` vs `/owner/login`).

### Backend (Spring Boot 3.5 / MongoDB / Caffeine)
- **DTO Validation Gaps on Profile/Settings Forms:** Cross-check `@NotBlank` / `@Pattern` fields (`UpdateOwnerProfileRequest` requires `email` + `whatsappNumber`, yet settings form may omit them).
- **200/201 Returned on Business Failure:** Check services/controllers returning `new MessageResponse(true, "Error...")` inside `HttpStatus.CREATED` / `OK` instead of throwing an exception mapped by `GlobalExceptionHandler`.
- **Case-Sensitive Mongo Email Lookups:** Every `OwnerRepository.findByEmail(...)` call fails for mixed-case emails when `AuthService` and `PGService` use `findByEmailIgnoreCase(...)`.
- **Cache Eviction Holes (`@CacheEvict`):** Changing owner `verificationStatus` or deleting/updating PGs must evict **all** dependent Caffeine caches (`approvedPGs`, `pgDetails`, `publicCities`, `publicStats`, etc.).
- **Startup Blocking External Calls:** Look for `@PostConstruct` or `CommandLineRunner` hooks executing remote DB/network calls synchronously on startup (`ContactController` TTL index creation).
- **N+1 Queries & Full-Collection Scans:** Check loops calling `findById` per PG or `findAll()` in admin overview / public filters (`StudentService`, `AdminService`, `SearchService`).
- **Orphaned Cloudinary Assets & Broken Rollbacks:** Deleting a PG (`PGService.deletePG`, `AdminService.deletePG`) or replacing images must destroy associated Cloudinary assets cleanly.
- **Startup Profile / Container Mismatches:** Check `Dockerfile` profiles (`SPRING_PROFILES_ACTIVE=prod` vs missing `application-prod.properties`), Java version parity (`17` vs `21`), and required env vars (`.env.example` vs `application.properties`).

## 3. Severity Classification (`docs/BUGS.md`)
Classify every finding cleanly with evidence (`file:line` or exact command/response) and `CONFIRMED` / `SUSPECTED` status:
- **P0 (Blocker):** Broken auth/route guard, live data leak, core PG create/login/visibility broken, data corruption, crash on boot.
- **P1 (Critical):** Major admin/owner workflow broken (`Page<PG>` mismatch, profile settings error, broken image delete), false data/pricing shown, security medium-high issue.
- **P2 (Important):** Incomplete placeholders, poor error states, N+1 queries, dead routes/buttons, missing pagination, SEO/cache stale bug.
- **P3 (Polish):** UI alignment on 320px/768px, copy/typos, dead code/hygiene.
