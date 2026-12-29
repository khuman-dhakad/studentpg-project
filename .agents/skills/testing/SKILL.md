---
name: testing
description: Safe test execution, live-DB isolation verification, and test-authoring workflow for StudentPG (JUnit 5 / Spring Boot Test + Vitest + local Docker MongoDB). Always consult before writing or running backend/frontend tests.
---

# StudentPG Testing & Isolation Skill

Follow this protocol whenever writing tests, verifying fixes, or running test suites in this repository.

## 1. Mandatory Live-DB Isolation Protocol (Verify First)
Backend tests MUST NEVER touch the live MongoDB Atlas cluster even when `backend/.env` contains live credentials:
1. Confirm `backend/src/test/resources/.env.properties` exists and redirects `spring-dotenv` away from `backend/.env` (`filename=.env.test.nonexistent`, `ignoreIfMissing=true`).
2. Confirm `backend/src/test/resources/application-test.properties` sets `spring.data.mongodb.uri=mongodb://127.0.0.1:27017/studentpg_test` directly (no `${MONGO_URI}` fallback to live env).
3. Confirm `backend/pom.xml` Surefire forces loopback `MONGO_URI` and `spring.profiles.active=test`.
4. Confirm `TestMongoSafetyEnvironmentPostProcessor` (`src/test/resources/META-INF/spring.factories`) runs on test contexts and rejects any `mongodb+srv://` or non-loopback host.
5. Before running `@DataMongoTest` suites (`ContactControllerAtomicityTest`), ensure local Docker `mongo:7` is running on `127.0.0.1:27017`:
   ```powershell
   docker run -d --name studentpg-test-mongo -p 27017:27017 mongo:7
   ```
   (If Docker Desktop is stopped on Windows, ask the user to launch Docker Desktop / start `com.docker.service`.)

## 2. Standard Verification Commands

### Backend (`D:\My-Project-Best-PG\backend`)
- **Full unit + integration suite:** `.\mvnw.cmd test`
- **Single test class (fast loop):** `.\mvnw.cmd test "-Dtest=ClassName"`
- **Production JAR build check:** `.\mvnw.cmd clean package -DskipTests`
- Report **exact** Surefire totals (`Tests run`, `Failures`, `Errors`, `Skipped`), including `@Nested` test classes (`target/surefire-reports/*.txt`).

### Frontend (`D:\My-Project-Best-PG\frontend`)
- **Lint:** `npm run lint`
- **Type check:** `npx tsc --noEmit`
- **Unit & Route Handler tests:** `npm test` (`vitest run`)
- **Production bundle check:** `npm run build` (confirm `ƒ Middleware` appears once `src/middleware.ts` is fixed)
- **Dependency audit:** `npm audit --omit=dev --audit-level=critical` (plus inspect full `npm audit --omit=dev` output)

## 3. Red-Green Regression Rule for Every Fix
For each bug or feature in Phase 4:
1. Write a focused failing test proving the bug or missing invariant first:
   - **Backend Controller / Auth:** `@WebMvcTest` + `@ActiveProfiles("test")` importing `SecurityConfig`, `JwtService`, `JwtAuthenticationFilter` (check cookies, status codes, roles, rate limits, error body structure).
   - **Backend Service / Business Rule:** JUnit 5 + Mockito covering happy path, case-insensitive emails, KYC+APPROVED visibility gate, IDOR attempts, cache eviction, and error status exceptions.
   - **Backend Persistence / Atomicity:** `@DataMongoTest` + `@ActiveProfiles("test")` against local Docker `mongo:7` verifying real queries, indexes, and atomic updates.
   - **Frontend Routes / Auth / Validation:** Vitest tests in `frontend/tests/` testing Next.js Route Handlers (`NextRequest`), cookie/JWT edge cases (`jose`), Zod schemas, and component regression behavior (`@testing-library/react`).
2. Confirm the new test fails on the unfixed code.
3. Implement the minimal fix.
4. Re-run the full backend AND frontend suites and verify zero skipped or relaxed assertions.
