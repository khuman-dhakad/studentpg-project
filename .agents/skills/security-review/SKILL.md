---
name: security-review
description: Application and infrastructure security review checklist for StudentPG (Spring Security + JJWT + Next.js jose/cookies + MongoDB + Cloudinary + Brevo + Vercel/Render deployment). Use when auditing endpoints, auth flows, file uploads, CORS/cookies, or secrets.
---

# StudentPG Security Review Skill

Use this checklist whenever reviewing changes or auditing vulnerabilities across authentication, authorization, transport, storage, and secrets handling.

## 1. Authentication, JWT & Session Lifecycle
- **Algorithm & Key Alignment:** Verify `frontend/src/auth/jwt.ts` (`jose`) and `backend/.../JwtService.java` (`jjwt`) enforce an exact explicit symmetric/asymmetric algorithm match (`HS512` or `HS256` with `>= 256-bit` key) and reject `alg=none` or unexpected algorithms.
- **Server-Side Secret Enforcement:** Verify `JWT_SECRET` and `CAPTCHA_SECRET` are required at boot/runtime with zero hardcoded fallback strings and are NEVER prefixed with `NEXT_PUBLIC_`.
- **Cross-Site Cookie Security (`studentpg.in` -> `api.studentpg.in`):**
  - Production: `HttpOnly=true`, `Secure=true`, `SameSite=None`, `Path=/` (verify `Cookie`/`SameSite` interaction in `AuthController` and `frontend/src/auth/cookies.ts`).
  - Local dev (`localhost` HTTP): `COOKIE_SECURE=false`, `COOKIE_SAME_SITE=Lax`, empty `COOKIE_DOMAIN`.
- **Token Revocation & Email Changes:** Changing password, resetting password, deactivating an account, OR changing account email MUST increment `tokenVersion` (`StudentPgUserDetails`), invalidate active sessions, and reset `emailVerified` when email changes.
- **Portal Role Isolation:** `/api/auth/owner/login` and `/api/auth/admin/login` (and Spring Security rules) must enforce that an `OWNER` cannot hold an active admin session and `ADMIN` precedence prevents account shadowing.

## 2. Authorization, IDOR & Business Gate Enforcement
- **Double Public Visibility Gate (Backend Mandatory):** Every public endpoint (`/api/public/**`, `/api/student/**`, `/api/search/**`) MUST enforce **BOTH**:
  1. `pg.approvalStatus == ApprovalStatus.APPROVED`
  2. Owning `Owner` has `verificationStatus == VerificationStatus.VERIFIED` AND `active == true`.
- **IDOR / Ownership Derivation:** Owner PG and notification endpoints (`PGController`, `NotificationController`, `OwnerController`) MUST derive `ownerId` exclusively from authenticated `SecurityContextHolder` principal (`ownerId`), never trusting `ownerId` in payload/params.
- **Admin Endpoint Guard:** Every endpoint in `AdminController` and `OwnerVerificationAdminController` MUST enforce `hasRole("ADMIN")` both at `SecurityConfig` and `@PreAuthorize` levels.
- **Next.js Middleware Guard:** `frontend/src/middleware.ts` must verify JWT signature + expiry + role cleanly before rendering `/owner/*` or `/admin/*` App Router pages (fail-closed redirect on missing/invalid/expired/mis-routed tokens).

## 3. Injection, Input Validation & Abuse Controls
- **NoSQL Injection Prevention:** Verify `InputSanitizer.isSafe(...)` and regex/Criteria escaping (`Pattern.quote(...)`) are applied on all user search strings (`q`, `city`, `landmark`) before building Spring Data Mongo `Criteria.regex(...)`.
- **Server-Side Bounds & Sizes:** All public and authenticated DTOs (`ContactRequest`, `ReportIssueRequest`, `OwnerRegisterRequest`, `PG`) enforce `@NotBlank`, `@Size` max lengths, numeric bounds, and array/file count caps (`max 10 images`, `<= 5 MB/file`).
- **Rate Limiting Behind Proxies (Vercel / Render / Cloudflare):**
  - `AuthRateLimitingFilter` resolves client IP from `X-Forwarded-For` ONLY when `remoteAddr` is in configured trusted proxy CIDR/IPs (note right-most / trusted hop extraction so client cannot spoof arbitrary left-most headers).
  - Verify `429 Too Many Requests` with `Retry-After` on login, registration, OTP verify/resend, and password reset endpoints.
- **CAPTCHA & Replay Prevention:** `/api/public/captcha` tokens must use HMAC verification (`CAPTCHA_SECRET`), short TTL, honeypot rejection, and atomic MongoDB one-time consumption (`findAndModify` on `used=false`).

## 4. File Uploads, KYC Privacy & Email Safety
- **Image Validation (`ImageValidator`):** Verify byte-level magic signatures, MIME parity, WebP RIFF chunk integrity, and `ImageIO` dimension/decode check (`<= 4096x4096`, `32B..5MB`).
- **Unassigned Upload Ownership:** Deleting temporary images (`deleteUnassignedImage`) MUST confirm the authenticated owner uploaded that `publicId` and that it is not attached to any existing PG.
- **KYC Documents:** Identity documents (`PAN`, `AADHAAR`, etc.) MUST be stored as private/authenticated Cloudinary resources (NEVER raw Mongo binary or public CDN URLs) and streamed strictly via `ROLE_ADMIN` endpoint without PII leakage in logs.
- **HTML & Header Injection:** Verify `escapeHtml(...)` wraps every user-supplied field in Brevo and Nodemailer templates, and CR (`\r`) / LF (`\n`) are rejected in email addresses and subjects.

## 5. Secrets & Git History Hygiene
- Verify `.env`, `.env.local`, `.env.production`, `.pem`, `.key`, and credential files remain gitignored.
- Note any historical secret commits (`190f1b4`, `24f8ba2`, pre-`b46f5bb` CAPTCHA fallback) so exposed DB credentials and keys are rotated cleanly before production launch.
- Never print raw secrets in terminal output, error messages, logs, or markdown docs.
