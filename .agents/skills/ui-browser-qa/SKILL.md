---
name: ui-browser-qa
description: End-to-end UI, responsive layout, edge-case interaction, and browser console/network QA checklist for StudentPG across mobile, tablet, and desktop viewports. Use during Phase 2 browser verification and Phase 4/6 UI sign-off.
---

# StudentPG UI & Browser QA Skill

Use this workflow when manually or subagent-testing the running Next.js + Spring Boot application in a real browser (`browser` subagent or Chrome DevTools).

## 1. Responsive Viewport Matrix
Test **every core page** cleanly at all three breakpoints without horizontal overflow, clipped buttons, overlapping fixed bottom bars, or unreadable text:
- **Mobile Small:** `320px x 667px` (verify minimum width cards, step wizards, fixed contact bar clearance above `BottomNav`/`OwnerBottomNav`).
- **Mobile Modern:** `390px x 844px`
- **Tablet:** `768px x 1024px`
- **Desktop:** `1440px x 900px`

## 2. Core User Flows to Exercise End-to-End

### Student / Public Flows (`studentpg.in` / `http://localhost:3000`)
1. **Home (`/`):** Search bar autocomplete suggestions -> Popular Areas grid -> Stay Categories -> Featured PGs (empty state vs real approved+verified PGs).
2. **Search & Filter (`/search`, `/filter`):** City (`Bhopal`), locality/landmark query, budget filter, Boys/Girls/Unisex gender filter, amenities toggles, sort order (`rent asc/desc`, newest), pagination Prev/Next/page buttons, NoSQL/HTML special characters in query (`$ne`, `<script>`), empty query, empty state.
3. **PG Details (`/pg/[id]`):** Image gallery lightbox navigation (next/prev/close/Esc), real per-room pricing (no fake `1.25x`/`0.82x` rates), Contact Owner (`WhatsApp` / `tel:`), view-on-map link, non-approved or unverified-owner PG returns clean 404/not-found.
4. **Areas & Info (`/areas`, `/about`, `/how-it-works`, `/support`, `/privacy-policy`, `/terms-of-owner`):** All links work, zero dead CTA buttons or fake support ticket stubbing.
5. **Contact & Report Issue (`/contact`, `/report-issue`):** CAPTCHA fetch & refresh, honeypot stays hidden, invalid/wrong CAPTCHA shows real error, oversized/invalid file upload rejected cleanly, double-submit blocked while `loading === true`.

### Owner Flows (`/owner/*`)
1. **Register + OTP + Resend (`/owner/register`):** Field validation errors (name, email, Indian 10-digit mobile, optional WhatsApp, password confirm, T&C checkbox), OTP step survives browser refresh via storage recovery, cooldown timer / resend errors clearly displayed.
2. **Login + Logout (`/owner/login`):** Invalid password error, unverified email rejection, valid login persists across hard refresh (`F5` / SSR `/api/auth/session` verified), Admin login on owner form or vice versa handled cleanly by role rules, logout invalidates session and blocks back-button access to `/owner/dashboard`.
3. **Add PG Wizard (`/owner/add-pg`):** Works BEFORE KYC is completed (saved as `PENDING` / private to owner); per-step validation prevents skipping mandatory fields; image upload `< 5` blocked with actionable feedback; Cloudinary failure cleans up unassigned images; hard refresh preserves local draft.
4. **Dashboard, Edit & Delete (`/owner/dashboard`, `/owner/edit-pg/[id]`):** Stats match real PG counts; edit loads existing `enum` values cleanly; deleting listing shows inline error/success banner (not cryptic alert) and updates list.
5. **Profile, Settings & KYC Verification (`/owner/profile`, `/owner/settings`):** Profile update saves reliably across both pages; password change / reset invalidates stale sessions; KYC modal validates doc formats (`AADHAAR`/`PAN`/`PASSPORT`/`DL`/`VOTER_ID`) and uploads privately.
6. **Notifications (`NotificationBell`):** Unread badge count matches unread list; mark-as-read & delete update UI and survive refresh.

### Admin Flows (`/admin/login`, `/admin`)
1. **Unauthenticated Direct Access (`/admin`):** Edge middleware MUST redirect server-side before rendering `/admin` HTML (`307`/`302` to `/admin/login`).
2. **Dashboard Overview (`/admin`):** Real counts, real growth/activity metrics (no `12%` / `8%` / `15%` / `1243` placeholders), working Approve / Reject (with reason) / Delete actions.
3. **PG Listings & Approvals Queue:** Tab filters (`All`, `Pending`, `Approved`, `Rejected`), inspect PG modal (including `PENDING` PGs whose public route isn't live yet!), approve updates both list and cache.
4. **Owner KYC Verification Queue:** View authenticated KYC document securely via `/api/admin/owner-verifications/{id}/document`, approve/reject triggers cache eviction + public visibility update + notification.

## 3. Edge Cases & Browser Telemetry Checks (Mandatory)
- **Empty / Boundary Inputs & Special Characters:** Test whitespace-only strings, very long strings, unicode names, `<script>`, `{"$gt":""}`.
- **Resilience:** Test **double-click** on submit/approve buttons (`disabled={isSubmitting}`), **hard refresh (`Ctrl+Shift+R`)** mid-session and mid-registration, **slow network (3G throttling)** loading states, and **expired/tampered cookie** (`401` graceful redirect).
- **Console & Network Cleanliness:** Zero uncaught React errors, zero hydration mismatches, zero unexpected `404`/`500` responses, and zero broken `next/image` asset URLs in DevTools Console/Network.
