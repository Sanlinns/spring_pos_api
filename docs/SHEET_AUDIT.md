> Historical audit. See [sheet-api-contract.md](sheet-api-contract.md) for the current Office HS256 contract and revised API.

# Sheet verification — 2026-12-01

Status: **FOUND**. The implementation already existed as untracked local files when this audit began. No missing core module files were found. It is not present in the current Git commit.

## Repository

- Supplied working directory: `C:/Users/Owner/Desktop/pos_project/backend_spring_boot` (not a Git root).
- Actual repository: `C:/Users/Owner/Desktop/pos_project/backend_spring_boot/spring_pos_api`.
- Origin fetch/push: `https://github.com/Sanlinns/spring_pos_api.git` — correct repository.
- Branch: `main`; local `main` and cached `origin/main` both point to `a301a6b6c6b7bb90d20e57e0160252f4280ee52e`.
- Recent commits: `a301a6b update cash`, `881822e update list`, `61b6aa9 update imageuploade`, `79ed60b update delete v2`, `d2659c4 update delete v1`, `95ca2c9 update delete`.
- Only local `main` and remote-tracking `origin/main` are available. Neither tracked tree contains the Sheet directory. No remote fetch was performed, so branches not available locally were not inspected.
- Working tree was already dirty: Product source/tests, V59 (staged and further modified), V60, JWT filter, application YAML, and untracked Sheet implementation/tests/documentation. Those existing edits were preserved. No checkout, reset, commit or push was performed.

## Exact existing Sheet paths

Paths are relative to the actual repository root:

```text
src/main/java/com/binhlaig/pos/modules/sheet/controller/WorkbookController.java
src/main/java/com/binhlaig/pos/modules/sheet/service/WorkbookService.java
src/main/java/com/binhlaig/pos/modules/sheet/repository/WorkbookRepository.java
src/main/java/com/binhlaig/pos/modules/sheet/entity/Workbook.java
src/main/java/com/binhlaig/pos/modules/sheet/security/SheetSecurityConfig.java
src/main/java/com/binhlaig/pos/modules/sheet/exception/WorkbookExceptionHandler.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/CreateWorkbookRequest.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/UpdateWorkbookRequest.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/RenameWorkbookRequest.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/StarWorkbookRequest.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/WorkbookResponse.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/WorkbookSummaryResponse.java
src/main/resources/db/migration/V61__create_sheet_workbooks.sql
src/test/java/com/binhlaig/pos/modules/sheet/WorkbookApiTest.java
src/test/java/com/binhlaig/pos/modules/sheet/WorkbookPostgresTest.java
docs/SHEET_BACKEND.md
```

There is no literal `WorkbookRequest.java`; create/update use separate request records. The API base string appears in the controller, tests, and backend documentation. `sheet.workbooks` appears in V61 and documentation; the entity maps it with separate schema/table attributes.

## Database and API

Read-only transactions against local Docker container `pos_db`, database `posdb`, confirmed `sheet` and `sheet.workbooks` exist. Flyway history version 61 (`create sheet workbooks`) has `success=true`. No migrations or writes were executed against this application database.

Confirmed columns: UUID `id`; non-null `owner_id`, `name`, JSONB `data`, `starred`, BIGINT `revision`, TIMESTAMPTZ `created_at` and `updated_at`; nullable TIMESTAMPTZ `last_opened_at` and `deleted_at`. Confirmed primary key, object-only JSON constraint, nonblank name constraint, and four owner-leading partial indexes.

All five requested endpoints are registered and exercised by MVC tests:

| Method | Path | Result |
|---|---|---|
| GET | `/api/sheet/workbooks` | Owner-scoped metadata page |
| POST | `/api/sheet/workbooks` | 201, persisted workbook |
| GET | `/api/sheet/workbooks/{id}` | Owner-scoped workbook; records open time and advances revision |
| PUT | `/api/sheet/workbooks/{id}` | Requires revision; stale updates return 409 |
| DELETE | `/api/sheet/workbooks/{id}` | 204, soft delete |

Component scanning includes `com.binhlaig.pos`; JPA entity/repository packages are below the application package. Existing JPA, PostgreSQL, Flyway PostgreSQL, validation, Security and JJWT dependencies suffice. Ownership comes exclusively from authenticated JWT subject. JPA `@Version` enforces concurrent-write protection. Exception advice is scoped to Sheet.

## Authentication and fixes

Sheet has an ordered, stateless chain restricted to `/api/sheet/**`. It verifies independent RSA RS256 signatures, issuer, audience, subject, issued-at, expiry and maximum token lifetime. The existing POS filter excludes Sheet paths. Sheet does not call POS/Factory/Staff session authentication. No Redis authentication implementation or dependency was found. Tests verify Sheet requests bypass POS services and Sheet tokens cannot authenticate POS endpoints.

This is compatible with a Next.js server bridge that validates Better Auth sessions and signs short-lived tokens with a dedicated private key. Better Auth cookies themselves are not accepted as JWTs. Actual Next.js integration and deployed keys were not available for end-to-end verification. See `SHEET_BACKEND.md` for the bridge contract.

Changes made during this audit:

- Modified `docker/docker-compose.yml`: forward all five Sheet settings and browser CORS origins to the API container. Previously setting them in Compose's `.env` did not forward them into the container.
- Modified `.env.example`: document independent public-key/issuer/audience configuration and optional limits/CORS.
- Modified `src/test/java/com/binhlaig/pos/auth/BusinessTypeAuthTest.java`: update two refresh mocks to the three-argument overload actually used by AuthService. This fixes six existing parameterized errors without changing production authentication.
- Created `docs/SHEET_AUDIT.md` (this report).

No Sheet Java files or migrations needed creation or modification during this audit; they were already present locally.

Required Sheet authentication settings: `SHEET_JWT_PUBLIC_KEY_BASE64` (base64 X.509 RSA public key DER, minimum 2048 bits), `SHEET_JWT_ISSUER`, `SHEET_JWT_AUDIENCE`. Optional: `SHEET_JWT_MAX_TTL_SECONDS=300`, `SHEET_MAX_PAYLOAD_BYTES=10485760`, `CORS_ALLOWED_ORIGINS=http://localhost:3000`. Reuse existing PostgreSQL and POS configuration. Keep the Sheet private key only in Next.js server secrets. Missing Sheet verification settings reject Sheet access with 401.

## Current verification results

- Initial `mvnw.cmd -q verify`: 471 tests, six BusinessTypeAuthTest errors, no assertion failures; 258 skipped.
- After the mock fix, `mvnw.cmd -q verify` with dedicated Sheet database variables: exit 0; **471 tests, 215 passed, 256 skipped, zero failures/errors**. The packaged `target/pos-0.0.1-SNAPSHOT.jar` was produced.
- Sheet tests: nine MVC/security tests plus two real PostgreSQL tests passed. PostgreSQL 16 ran in a disposable `sheet-audit-test` container, separate from application storage. Tests validated V61 through Flyway, Hibernate schema mapping, JSONB, owner-filtered queries and a concurrent optimistic locking race. The disposable container was removed after testing.
- Docker Compose configuration validation with `.env.example`: exit 0.
- Logs: `sheet-audit-build.log`, `sheet-audit-verified.log`; XML reports: `target/surefire-reports`.

Remaining limits: 256 opt-in tests were skipped, including the whole-application startup test; a green build does not verify those paths or fresh full-history migration startup. The older `SHEET_BACKEND.md` verification section records an earlier run and its failures; this audit's results supersede those counts. Runtime Next.js authentication still requires matching keys/claims and deployment configuration. No existing application data was changed, and no Git changes were committed or pushed.
