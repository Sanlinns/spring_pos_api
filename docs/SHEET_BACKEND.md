> Historical RSA implementation notes. Superseded by [sheet-api-contract.md](sheet-api-contract.md) for current Office HS256 authentication, payload validation, pagination and metadata revisions.

# Binhlaig Sheet backend

## Project inspection and boundaries

The existing project is Spring Boot 3.5.10, Java 21, Maven Wrapper 3.9.12, Hibernate/JPA, PostgreSQL and Flyway. PostgreSQL is configured by `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`. Hibernate schema generation defaults to `none`; Flyway owns migrations under `src/main/resources/db/migration`.

Existing POS authentication uses JJWT 0.11.5, `JwtAuthFilter`, account/staff/admin principals, database-backed `SessionStore`/`SessionService`, and subscription checks. This checkout has no Redis dependency or Redis session implementation. Sheet does not invoke any of these services. The POS filter only gains a path exclusion for `/api/sheet` and `/api/sheet/**`, necessary because Spring also registers that component as a servlet filter. A new ordered security chain exclusively authenticates Sheet requests. All protected Sheet requests require a verified bearer JWT; CORS preflights are handled by Spring's existing CORS configuration.

The existing API returns response DTOs directly; errors use `timestamp`, `error`, `message`, and `path`. Sheet follows that shape, with scoped exception handling that masks internal failures. Existing uncommitted Product changes and V59/V60 migrations were preserved. No frontend code, dependencies, existing secrets, POS tables, or Factory tables were changed.

## Files and resulting structure

All paths below are relative to `spring_pos_api/`.

Created:

- `src/main/java/com/binhlaig/pos/modules/sheet/controller/WorkbookController.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/service/WorkbookService.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/repository/WorkbookRepository.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/entity/Workbook.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/dto/CreateWorkbookRequest.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/dto/UpdateWorkbookRequest.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/dto/RenameWorkbookRequest.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/dto/StarWorkbookRequest.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/dto/WorkbookResponse.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/dto/WorkbookSummaryResponse.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/security/SheetSecurityConfig.java`
- `src/main/java/com/binhlaig/pos/modules/sheet/exception/WorkbookExceptionHandler.java`
- `src/main/resources/db/migration/V61__create_sheet_workbooks.sql`
- `src/test/java/com/binhlaig/pos/modules/sheet/WorkbookApiTest.java`
- `src/test/java/com/binhlaig/pos/modules/sheet/WorkbookPostgresTest.java`
- `docs/SHEET_BACKEND.md`

Modified for this task:

- `src/main/java/com/binhlaig/pos/auth/jwt/JwtAuthFilter.java`: exclude Sheet requests.
- `src/main/resources/application.yml`: independent Sheet environment configuration.

```text
spring_pos_api/
|-- pom.xml, mvnw, mvnw.cmd, .mvn/
|-- docs/
|   `-- SHEET_BACKEND.md
|-- src/main/java/com/binhlaig/pos/
|   |-- admin/, auth/, calendar/, common/, config/, factory/, me/, owner/
|   |-- receipt/, receiptsetting/, restaurant/, shop/, shopfeature/
|   |-- staff/, storage/, task/, timecard/, user/
|   `-- modules/
|       |-- product/                 (existing)
|       `-- sheet/
|           |-- controller/WorkbookController.java
|           |-- service/WorkbookService.java
|           |-- repository/WorkbookRepository.java
|           |-- entity/Workbook.java
|           |-- dto/
|           |   |-- CreateWorkbookRequest.java
|           |   |-- UpdateWorkbookRequest.java
|           |   |-- RenameWorkbookRequest.java
|           |   |-- StarWorkbookRequest.java
|           |   |-- WorkbookResponse.java
|           |   `-- WorkbookSummaryResponse.java
|           |-- security/SheetSecurityConfig.java
|           `-- exception/WorkbookExceptionHandler.java
|-- src/main/resources/
|   |-- application.yml, application.properties
|   `-- db/migration/V61__create_sheet_workbooks.sql (alongside existing migrations)
`-- src/test/java/com/binhlaig/pos/modules/sheet/
    |-- WorkbookApiTest.java
    `-- WorkbookPostgresTest.java
```

## Migration

Flyway V61 creates the `sheet` schema and `sheet.workbooks` only. Columns: UUID `id`, VARCHAR(255) `owner_id` and `name`, JSONB `data`, BOOLEAN `starred`, BIGINT `revision`, TIMESTAMPTZ `created_at`, `updated_at`, `last_opened_at`, and nullable `deleted_at`. Name/data/owner/revision/timestamps have appropriate non-null constraints; last-opened is null until opened. JSON data must be an object. Hibernate generates UUIDs and manages `@Version`.

Owner-leading partial indexes cover active updated-date lists, starred active files, trashed files, and recent opened files. No foreign key to POS accounts is introduced: Sheet owners are Better Auth subject strings. No SQL cell table is created. The app database role must have permission to create the schema/table/indexes, or your normal migration role must apply V61 first. Run the usual application startup to apply pending migrations; do not enable Hibernate `create` or reset existing migration history.

JSONB preserves object fields, nested arrays and frontend-specific extensions; PostgreSQL can normalize object key order and numeric representation. Spreadsheet formulas and styles are opaque data and are not evaluated or sanitized into a different workbook model. Tabs, cells, formula strings, fonts, colors, alignment, rotation, strikethrough, dimensions, merges, number/percentage/date/time formats and MMK/USD/THB/JPY currency identifiers can all remain in the frontend's JSON structure.

## Environment

| Variable | Required/default | Meaning |
|---|---|---|
| `SHEET_JWT_PUBLIC_KEY_BASE64` | Required to authenticate Sheet | Base64 of an RSA public key in X.509 SubjectPublicKeyInfo DER format; minimum 2048 bits. Not a PEM string. |
| `SHEET_JWT_ISSUER` | Required to authenticate Sheet | Exact trusted bridge issuer, e.g. `https://sheet.binhlaig.com`. |
| `SHEET_JWT_AUDIENCE` | Required to authenticate Sheet | Exact single-string audience, e.g. `binhlaig-sheet-api`. |
| `SHEET_JWT_MAX_TTL_SECONDS` | `300` | Maximum `exp - iat`, allowed configuration 1?3600 seconds. |
| `SHEET_MAX_PAYLOAD_BYTES` | `10485760` (10 MiB) | Maximum complete POST/PUT/PATCH request body; workbook JSON is also checked in the service. |
| `CORS_ALLOWED_ORIGINS` | Existing configuration | Comma-separated browser frontend origins, including localhost for development and the actual Sheet frontend origin for production. |

Reuse existing PostgreSQL variables and existing POS JWT settings. Missing Sheet key/issuer/audience fails closed with 401 while allowing existing POS startup. Malformed or weak configured keys fail startup. A missing or invalid POS JWT secret still follows the project's existing startup requirements. No Sheet private key belongs in the backend.

Generate a separate bridge keypair outside the repository, using your normal secrets tooling. For example, with OpenSSL:

```sh
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out sheet-private.pem
openssl pkey -in sheet-private.pem -pubout -out sheet-public.pem
openssl pkey -pubin -in sheet-public.pem -outform DER -out sheet-public.der
openssl base64 -A -in sheet-public.der
```

Use the final output as `SHEET_JWT_PUBLIC_KEY_BASE64`. Keep the private PEM only in Next.js server secrets. Set these in deployment secret/environment management, not committed production files. A reverse proxy may enforce an additional request size limit; align it with this body limit.

## API contract and examples

Development base: `http://localhost:8080/api/sheet/workbooks`.
Production base: `https://api.binhlaig.com/api/sheet/workbooks`.

All calls below use `Authorization: Bearer <bridge-token>`. Never send POS access/refresh tokens or Better Auth session cookies as the Sheet bearer token. Request JSON must use `Content-Type: application/json`.

Create: `POST /api/sheet/workbooks` (also accepts trailing slash), HTTP 201:

```json
{
  "name": "Monthly budget",
  "data": {
    "tabs": [{
      "id": "tab-1",
      "name": "Budget",
      "cells": {
        "A1": {"value": 12500, "numberFormat": "#,##0 MMK", "font": {"bold": true}},
        "B1": {"formula": "=A1*2", "backgroundColor": "#fff0cc"}
      },
      "rowHeights": {"1": 28},
      "columnWidths": {"A": 140},
      "mergedCells": ["A3:B3"]
    }]
  }
}
```

Example response (UUID/timestamps vary):

```json
{
  "id": "5d3ceaa6-181a-4ad4-ac21-a6c30b0ea423",
  "name": "Monthly budget",
  "data": {"tabs": []},
  "starred": false,
  "revision": 0,
  "createdAt": "2026-12-01T08:00:00Z",
  "updatedAt": "2026-12-01T08:00:00Z",
  "lastOpenedAt": null,
  "deletedAt": null
}
```

The response `data` contains the complete supplied object; abbreviated to an empty tabs array above for readability.

Open: `GET /{id}`, HTTP 200, full response above with actual JSON data. Opening records `lastOpenedAt` and advances the revision, so always use the revision returned by the latest operation.

Save: `PUT /{id}`, HTTP 200, full workbook including the updated revision:

```json
{"revision": 1, "data": {"tabs": [{"id": "tab-1", "name": "Budget", "cells": {"A1": {"value": 25000}}}]}}
```

The supplied revision must match the latest server revision. A missing/negative revision returns 400. A stale revision or a database optimistic locking race returns 409. Data replaces the previous whole workbook object atomically; omitted workbook fields are not merged with previous data.

Lists: `GET /?page=0&size=20&search=budget&sort=updatedAt&direction=desc`, HTTP 200. Search is case-insensitive literal substring matching. Pages are zero-based; size is 1?100. Sort supports `updatedAt` or `lastOpenedAt`; direction is `asc` or `desc`, with UUID tie-breaking. `starred=true` filters active favorites; `recent=true` includes only previously opened workbooks and sorts by last-opened date (newest by default). Filters can be combined. `GET /trash` uses the same pagination/search/sorting options on trashed workbooks.

```json
{
  "content": [{
    "id": "5d3ceaa6-181a-4ad4-ac21-a6c30b0ea423",
    "name": "Monthly budget", "starred": false, "revision": 2,
    "createdAt": "2026-12-01T08:00:00Z", "updatedAt": "2026-12-01T08:01:00Z",
    "lastOpenedAt": "2026-12-01T08:00:30Z", "deletedAt": null
  }],
  "totalElements": 1, "totalPages": 1, "number": 0, "size": 20
}
```

Spring Page also emits pagination metadata such as `first`, `last`, and `numberOfElements`. Metadata queries select only summary columns, not JSONB data.

| Method/path (relative to base) | Body | Success |
|---|---|---|
| `PATCH /{id}/name` | `{"name":"New name"}` | 200, full workbook |
| `PATCH /{id}/star` | `{"starred":true}` | 200, full workbook |
| `POST /{id}/duplicate` | None | 201, new workbook, revision 0, name suffix ` (copy)`, unstarred |
| `DELETE /{id}` | None | 204, move active workbook to trash |
| `GET /trash` | None | 200, metadata page |
| `POST /{id}/restore` | None | 200, restored workbook |
| `DELETE /{id}/permanent` | None | 204, only permitted when already trashed |

Active operations cannot access trashed files. Restore and permanent-delete only accept trashed files. All ID operations query by both ID and validated subject. Unknown IDs, other owners' IDs, or wrong lifecycle state return the same 404. Owner fields supplied by clients do not select the owner.

Error example:

```json
{
  "timestamp": "2026-12-01T08:02:00Z",
  "error": "CONFLICT",
  "message": "Workbook changed; reopen before saving",
  "path": "/api/sheet/workbooks/5d3ceaa6-181a-4ad4-ac21-a6c30b0ea423"
}
```

Validation/invalid UUID/malformed JSON: 400; missing/invalid bearer credentials: 401; denied CORS/security access: 403; missing/inaccessible workbook: 404; concurrency conflict: 409; oversized body: 413; masked unexpected failure: 500. JSON error bodies do not contain secrets, credentials, SQL errors, or stack traces.

## Better Auth integration for the next frontend task

1. Add a Next.js server-only bridge route. Read and validate the current Better Auth session on the server using your application's existing Better Auth server API. Return 401 when there is no valid session. Apply your session-route CSRF/origin protections and return `Cache-Control: no-store`.
2. Derive `sub` exclusively from the stable authenticated Better Auth user ID. Do not accept a user ID, issuer, audience, or signing key from request input.
3. Sign an RS256 JWT with the dedicated server-only RSA private key. Required claims: `sub`, exact configured `iss`, exact single-string `aud`, integer `iat` (current Unix seconds), and `exp` (e.g. current time + 120 seconds). `exp - iat` must not exceed the backend's configured maximum. Use synchronized clocks. HMAC tokens, unsigned tokens, missing expiry/issued-at, future issued-at, and invalid signatures are rejected.
4. Either return the short-lived token for use in a browser Authorization header, or proxy Sheet API calls through server routes and keep bearer tokens server-side. Never expose the private key through a `NEXT_PUBLIC_` variable. Backend public key configuration must match this private key; this initial version supports one verification key rather than JWKS rotation.
5. Use the backend endpoints above, with the complete frontend JSON under `data`. Keep the latest server `revision` after opening, saving, renaming, starring, and restoring.
6. Debounce autosave (e.g. 500?1000 ms) and allow only one save in flight per workbook. If edits occur during a save, queue the newest snapshot and save it with the revision returned by the completed request. A 409 requires a reload/merge decision; do not automatically overwrite using a newly fetched revision. Keep local edits available for conflict recovery.
7. Refresh the bridge token through a valid Better Auth session before expiration or after a 401. Better Auth sign-out prevents minting new bridge tokens; already issued stateless tokens remain valid until their short expiry. This does not use POS Redis/session revocation or refresh cookies.
8. Configure the existing `CORS_ALLOWED_ORIGINS` to include the exact browser frontend origin if calling the API directly. Development API URL and production API URL are listed above. A server-side proxy does not need browser-to-API CORS.

## Local test and build instructions

Run from `spring_pos_api/` with JDK 21. Maven is provided by the wrapper, so global Maven is unnecessary:

```powershell
./mvnw.cmd '-Dtest=WorkbookApiTest' test
./mvnw.cmd clean verify
```

`WorkbookApiTest` tests the actual Sheet security chain, real RSA-signed JWT verification and MVC endpoints with a mocked repository; it needs no database. It covers create/save/open, lists/search, rename, star, duplicate, trash/restore/permanent delete, ownership for every ID operation, revision and lock-conflict responses, malformed/oversized payloads, invalid JWT claims/signature, CORS preflight, and POS token isolation.

`WorkbookPostgresTest` is opt-in and requires a dedicated database whose name is exactly `sheet_test`. It runs V61 using a separate Flyway history table, validates the mapping, verifies a pre-existing sentinel table is unchanged, exercises real JSONB/list/lifecycle behavior, and races two real transactions to verify `@Version`. It deletes workbook rows before each test, so never point it at application storage.

Example isolated test database (Docker):

```powershell
docker run --detach --rm --name sheet-test -e POSTGRES_DB=sheet_test -e POSTGRES_USER=sheet_test -e POSTGRES_PASSWORD=sheet_disposable_test -p 127.0.0.1:55439:5432 postgres:17
$env:SHEET_TEST_URL='jdbc:postgresql://localhost:55439/sheet_test'
$env:SHEET_TEST_USER='sheet_test'
$env:SHEET_TEST_PASSWORD='sheet_disposable_test'
./mvnw.cmd '-Dtest=WorkbookApiTest,WorkbookPostgresTest' test
docker stop sheet-test
```

Wait for PostgreSQL readiness before running tests. The existing whole-application `PosApplicationTests` additionally requires a separate disposable `pos_application_test` database and `APPLICATION_TEST_URL`, `APPLICATION_TEST_USER`, `APPLICATION_TEST_PASSWORD`, plus the existing valid base64 POS JWT secret (`JWT_SECRET`). It runs the complete Flyway history during startup, including V61. Other pre-existing PostgreSQL test classes retain their own opt-in environment variables; tests skipped for missing variables are reported separately.

## Verification results

Verified on 2026-12-01 with OpenJDK 21.0.11 and Maven Wrapper 3.9.12:

- New Sheet tests: **11 passed**, including 9 MVC/security tests and 2 real PostgreSQL tests against an isolated PostgreSQL 17 container. JSONB mapping, Flyway V61, ownership, search/lifecycle behavior, and a real two-transaction optimistic locking race passed.
- Full requested suite (`./mvnw.cmd -q clean verify`, with Sheet and full-application disposable database opt-ins enabled): **471 tests, 209 passed, 255 skipped, 7 errors, 0 assertion failures**. Six errors are parameterized cases in the existing `BusinessTypeAuthTest`; its mock stubs older `SessionService.create`/`refresh` overloads while unchanged `AuthService` calls newer overloads, leaving `issued` null. The seventh is the existing `PosApplicationTests` startup: V26 fails on a fresh database with `relation "pos_receipts" does not exist`, before V61 is reached. The affected authentication source/test and V26 are unchanged by this task. They remain unresolved to preserve the requested scope.
- Remaining suite excluding only those two existing failing classes: **464 tests, 209 passed, 255 skipped, 0 failures/errors**. Command: `./mvnw.cmd -q clean verify '-Dtest=!BusinessTypeAuthTest,!PosApplicationTests'` with the Sheet PostgreSQL test variables set. Skips are pre-existing opt-in tests whose own environment variables were not configured; they do not establish coverage of those database paths.
- Explicit packaged build: `./mvnw.cmd -DskipTests verify` returned **Maven exit code 0 / BUILD SUCCESS**. Artifact: `target/pos-0.0.1-SNAPSHOT.jar`.
- Local logs (ignored by Git): `sheet-full-build.log`, `sheet-verified-build.log`, and `sheet-package.log`; current XML test reports are in `target/surefire-reports`.
- The disposable test container was removed after verification. No existing application database was used, no application records were modified, and no changes were pushed.

The Sheet implementation is complete. A completely green unfiltered suite and full startup from an empty database remain blocked by the two existing issues above. Production rollout still requires provisioning the separate bridge keypair, issuer/audience and frontend CORS origin through your normal environment management. Full migration history startup could not reach V61 on the empty application database; V61 itself was successfully applied and validated separately with Flyway against PostgreSQL.
