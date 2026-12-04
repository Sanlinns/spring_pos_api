# Binhlaig Sheet Business API contract

This is the current Office HS256 contract and supersedes the older RSA instructions in SHEET_BACKEND.md and SHEET_AUDIT.md. The backend repository is `Sanlinns/spring_pos_api`; the local Git root is the nested `spring_pos_api` directory, on branch `main` at `a301a6b`. No AGENTS.md was found in the repository or checked parent directories. The module already existed as untracked local files; this task updates it rather than replacing unrelated changes.

Free Edition remains public, browser-local and independent of this API. Only Business Edition uses Better Auth plus this API. Better Auth users/accounts/sessions stay in the frontend's MongoDB. PostgreSQL workbook ownership is the stable Better Auth user ID string, with no POS user, shop, staff, subscription or session dependency. No frontend files were modified.

## Configuration and deployment

| Environment variable | Value |
|---|---|
| OFFICE_JWT_SECRET_BASE64 | Required: standard Base64 of at least 32 cryptographically random bytes; dedicated to Office, different from POS JWT_SECRET/APP_JWT_SECRET |
| OFFICE_JWT_ISSUER | Defaults to `binhlaig-office` |
| OFFICE_JWT_AUDIENCE | Defaults to `binhlaig-sheet-api` |
| SHEET_MAX_PAYLOAD_BYTES | Defaults to 10485760 (10 MiB), includes complete request body |
| CORS_ALLOWED_ORIGINS | Comma-separated exact browser origins; include the frontend's actual origin |
| SPRING_DATASOURCE_URL | Existing PostgreSQL JDBC URL |
| SPRING_DATASOURCE_USERNAME | Existing PostgreSQL user |
| SPRING_DATASOURCE_PASSWORD | Existing PostgreSQL password |

Missing, malformed Base64, or short Office secrets disable Office authentication: all protected Sheet requests receive 401; existing POS services can still start. Blank issuer/audience also fail closed. Do not use the previous SHEET_JWT_PUBLIC_KEY_BASE64 settings: RSA Sheet tokens are no longer accepted. No real key is included in this repository. Generate and provision a random secret through your secret manager, share it only between Spring Boot and the Next.js server, and never print it or expose it through NEXT_PUBLIC_ variables. Since HS256 is symmetric, both servers holding this key can sign tokens.

`docker/docker-compose.yml` forwards the Office variables, payload limit and CORS setting into the API container; `.env.example` documents them. Set them in the existing local `.env` (never commit real values) or service/container secret configuration. Retain all existing POS settings unchanged. The supplied Compose service also reads `.env` through env_file. Redeploy/recreate the API service through the normal deployment process after review; nothing is automatically deployed by this task.

Local API base: `http://localhost:8080/api/sheet/workbooks`.
Production API base: `https://api.binhlaig.com/api/sheet/workbooks`.
Use HTTPS in production. A server-side proxy avoids browser-to-API CORS; direct browser requests require the exact frontend origin in CORS_ALLOWED_ORIGINS.

Flyway uses existing V61__create_sheet_workbooks.sql. V59/V60 are already allocated to Product changes; V61 was already present and applied locally. No applied migration was edited and no duplicate migration was created. V61 creates only schema `sheet` and table `sheet.workbooks`, owner-leading partial indexes, a JSON-object check, and a nonblank-name check. The application/migration database role needs schema creation privileges on first deployment. Do not enable Hibernate create/create-drop/update or reset Flyway history on application storage.

## Office JWT

Send `Authorization: Bearer <token>` on every endpoint. All endpoints are protected; Better Auth cookies alone do not authenticate API requests. CORS preflight is handled without workbook access.

Algorithm: **HS256 only**. The signature uses decoded secret bytes, not the literal Base64 string. Required payload:

```json
{"sub":"verified-better-auth-user-id","iss":"binhlaig-office","aud":"binhlaig-sheet-api","iat":1796112000,"exp":1796112300,"type":"OFFICE"}
```

`sub` is a nonblank string up to 255 characters and is never parsed as an integer. `iss` and single-string `aud` must match backend configuration exactly. `iat` and `exp` are Unix seconds; issued-at must not be in the future, expiry must be after issued-at and after now, and exp minus iat must be at most 900 seconds. Use synchronized clocks. Invalid signature, missing claims, wrong type/algorithm/issuer/audience or expired tokens receive 401. POS USER, STAFF and SUPER_ADMIN tokens cannot bypass these requirements. Tokens are stateless; signing out stops future token minting but already issued tokens remain valid until expiry. Use short lifetimes (e.g. 120 seconds) and no-store responses.

Example Next.js App Router server route using `jose` and the frontend's existing Better Auth instance (adjust only the import path):

```ts
import { headers } from "next/headers";
import { SignJWT } from "jose";
import { auth } from "@/lib/auth";

export const runtime = "nodejs";
export async function POST(request: Request) {
  // Set OFFICE_FRONTEND_ORIGIN to the exact frontend origin in server configuration.
  if (!process.env.OFFICE_FRONTEND_ORIGIN ||
      request.headers.get("origin") !== process.env.OFFICE_FRONTEND_ORIGIN) {
    return new Response(null, { status: 403 });
  }
  const session = await auth.api.getSession({ headers: await headers() });
  if (!session?.user?.id) return new Response(null, { status: 401 });
  const encoded = process.env.OFFICE_JWT_SECRET_BASE64;
  if (!encoded) throw new Error("Office authentication is not configured");
  const key = Buffer.from(encoded, "base64");
  if (key.length < 32 || key.toString("base64") !== encoded) {
    throw new Error("Invalid Office authentication configuration");
  }
  const now = Math.floor(Date.now() / 1000);
  const token = await new SignJWT({ type: "OFFICE" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(session.user.id)
    .setIssuer(process.env.OFFICE_JWT_ISSUER ?? "binhlaig-office")
    .setAudience(process.env.OFFICE_JWT_AUDIENCE ?? "binhlaig-sheet-api")
    .setIssuedAt(now).setExpirationTime(now + 120).sign(key);
  return Response.json({ token, expiresAt: now + 120 }, {
    headers: { "Cache-Control": "no-store" }
  });
}
```

Derive the subject only from the verified server session; never accept an owner ID from browser input. Alternatively, keep the token server-side and proxy workbook requests through Next.js. The bridge route must retain the frontend's session/origin/CSRF protections. The example does not create MongoDB users or modify POS users.

## Workbook format

POST and PUT wrap the complete workbook object in `data`:

```json
{
  "type": "binhlaig-sheet",
  "version": 1,
  "sheets": [{
    "name": "Sheet 1",
    "cells": {"A1":"Hello","B1":"100","C1":"=SUM(B1:B10)"},
    "rotations": {}, "alignments": {}, "fills": {}, "fonts": {},
    "currencies": {}, "widths": {}, "heights": {}
  }]
}
```

`type` and integer version 1 are required. `sheets` must be a nonempty array; every sheet needs a nonblank name and the eight object maps shown above. Cell values, including formulas, must be strings. All additional fields and raw formatting-map values are preserved. Formula strings are never evaluated by the backend. The whole document is stored in one JSONB column, with no SQL cell rows. PostgreSQL may normalize JSON key ordering/numeric representation. Every POST/PUT/PATCH body is bounded before JSON deserialization; oversized bodies return 413. The workbook data is also size-checked in the service. PUT replaces the entire data object atomically; fields are not merged.

## Endpoints

Paths below are relative to `/api/sheet/workbooks`.

| Method | Path | Request | Success |
|---|---|---|---|
| GET | empty | List query parameters below | 200, metadata page |
| POST | empty | `{"name":"Budget","data":{...workbook...}}` | 201, full workbook |
| GET | `/{id}` | None | 200, full workbook; records lastOpenedAt |
| PUT | `/{id}` | `{"revision":3,"data":{...workbook...}}` | 200, full workbook |
| PATCH | `/{id}/name` | `{"revision":3,"name":"Renamed"}` | 200, full workbook |
| PATCH | `/{id}/star` | `{"revision":3,"starred":true}` | 200, full workbook |
| POST | `/{id}/duplicate` | None | 201, new workbook with ` (copy)` suffix, unstarred, revision 0 |
| DELETE | `/{id}` | None | 204, move to trash |
| GET | `/trash` | Same list query parameters | 200, trash metadata page |
| POST | `/{id}/restore` | None | 200, full restored workbook |
| DELETE | `/{id}/permanent` | None | 204, permanently delete own trashed workbook only |

`id` is a UUID. Names are nonblank, trimmed, at most 255 characters. Revision is a required nonnegative integer for PUT, rename and star. Active operations do not access trashed workbooks. Restore/permanent-delete require a trashed workbook. Missing/inaccessible/wrong-lifecycle IDs all return 404 without revealing ownership. ownerId fields, headers and query parameters never select the owner.

GET of an individual workbook records lastOpenedAt and advances revision. Store the revision from the latest returned workbook after every operation, including GET. DELETE/restore use the current database entity version for concurrent transaction protection; no revision parameter is required for lifecycle operations. Metadata modifications never replace the JSON document and are protected by both expected revision (rename/star) and JPA @Version. A concurrent writer causes 409.

Full response:

```json
{
  "id":"5d3ceaa6-181a-4ad4-ac21-a6c30b0ea423",
  "name":"Budget",
  "data":{"type":"binhlaig-sheet","version":1,"sheets":[{"name":"Sheet 1","cells":{},"rotations":{},"alignments":{},"fills":{},"fonts":{},"currencies":{},"widths":{},"heights":{}}]},
  "starred":false,"revision":0,
  "createdAt":"2026-12-01T09:00:00Z","updatedAt":"2026-12-01T09:00:00Z",
  "lastOpenedAt":null,"deletedAt":null
}
```

List parameters: `page=0` (zero-based), `size=20` (1?100), `search=` (case-insensitive literal name substring), `sort=updatedAt` (`updatedAt` or `lastOpenedAt`), `direction=desc` (`asc`/`desc`), `starred=false`, `recent=false`. `recent=true` filters to previously opened workbooks and forces lastOpenedAt sorting. Sorting adds UUID as a stable tie-breaker. Trash listing uses the same filters. Invalid pagination/sort parameters return 400.

Stable page response (no data field in each item):

```json
{"content":[{"id":"5d3ceaa6-181a-4ad4-ac21-a6c30b0ea423","name":"Budget","starred":false,"revision":0,"createdAt":"2026-12-01T09:00:00Z","updatedAt":"2026-12-01T09:00:00Z","lastOpenedAt":null,"deletedAt":null}],"totalElements":1,"totalPages":1,"number":0,"size":20,"first":true,"last":true}
```

Repository list queries select summary columns only and do not load the JSONB data column.

## Errors, conflicts and authenticated requests

Errors use `{"timestamp":"...","error":"CONFLICT","message":"Workbook changed; reopen before saving","path":"/api/sheet/workbooks/..."}`. Codes: 400 invalid payload/UUID/parameters/missing revision; 401 invalid or missing Office credentials; 403 security/CORS denial; 404 inaccessible workbook or wrong lifecycle; 409 stale revision or concurrent optimistic lock; 413 oversized body; 500 masked unexpected failure. Internal exceptions and credentials are not exposed.

On 409 preserve unsaved local edits, ask the user to reload/merge, and do not blindly retry using a newly fetched revision. Serialize/debounce autosaves, keeping only one save in flight per workbook, then use its returned revision for the queued edit. Refresh the Office token through the verified Better Auth session after expiry/401; never fall back to POS tokens. Local Free Edition drafts should upload only on explicit user action.

Example browser call after obtaining a short-lived bridge token:

```ts
const api = "http://localhost:8080/api/sheet/workbooks";
const authorization = { Authorization: `Bearer ${token}` };
const list = await fetch(`${api}?page=0&size=20&search=Budget`, {
  headers: authorization, cache: "no-store"
});
const created = await fetch(api, {
  method: "POST",
  headers: { ...authorization, "Content-Type": "application/json" },
  body: JSON.stringify({ name: "Budget", data: workbook })
});
// Check HTTP status before reading the success object.
const saved = await created.json();
await fetch(`${api}/${saved.id}`, {
  method: "PUT",
  headers: { ...authorization, "Content-Type": "application/json" },
  body: JSON.stringify({ revision: saved.revision, data: editedWorkbook })
});
```

For local integration set identical Office secrets/issuer/audience on both servers, configure the frontend origin and run Spring Boot with the existing PostgreSQL/Flyway configuration. For production provision the same contract through server secret management, use the production API base and exact HTTPS frontend origin, then explicitly deploy through the normal release workflow. Removing the frontend's unavailable-state feature flag/banner and wiring its bridge/API client is a separate frontend change; this task does not modify `Sanlinns/binhlaig-sheet`.

## Tests and operational limits

Run `./mvnw.cmd clean verify` with JDK 21. For real Sheet persistence tests provide SHEET_TEST_URL pointing to a disposable database named exactly sheet_test, plus SHEET_TEST_USER and SHEET_TEST_PASSWORD. The integration tests clear workbook rows in that dedicated database; never point them at application storage. Existing optional POS/Factory tests retain their separate environment opt-ins. The whole-application startup smoke test is skipped unless APPLICATION_TEST_URL points to a disposable pos_application_test database.

See the final implementation report for current build counts. No frontend was changed, no application records were modified, and no commit, push or deployment was performed.

## Files changed in the Office contract update

All paths are relative to `spring_pos_api/`.

Created during this update:

```text
src/main/java/com/binhlaig/pos/modules/sheet/security/OfficeJwtProperties.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/WorkbookPageResponse.java
src/test/java/com/binhlaig/pos/modules/sheet/OfficeJwtFailClosedTest.java
docs/sheet-api-contract.md
```

Existing local files modified during this update:

```text
src/main/java/com/binhlaig/pos/modules/sheet/security/SheetSecurityConfig.java
src/main/java/com/binhlaig/pos/modules/sheet/service/WorkbookService.java
src/main/java/com/binhlaig/pos/modules/sheet/controller/WorkbookController.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/RenameWorkbookRequest.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/StarWorkbookRequest.java
src/test/java/com/binhlaig/pos/modules/sheet/WorkbookApiTest.java
src/test/java/com/binhlaig/pos/modules/sheet/WorkbookPostgresTest.java
src/main/resources/application.yml
docker/docker-compose.yml
.env.example
docs/SHEET_BACKEND.md
docs/SHEET_AUDIT.md
```

Existing local files reused without changes during this update:

```text
src/main/java/com/binhlaig/pos/modules/sheet/entity/Workbook.java
src/main/java/com/binhlaig/pos/modules/sheet/repository/WorkbookRepository.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/CreateWorkbookRequest.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/UpdateWorkbookRequest.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/WorkbookResponse.java
src/main/java/com/binhlaig/pos/modules/sheet/dto/WorkbookSummaryResponse.java
src/main/java/com/binhlaig/pos/modules/sheet/exception/WorkbookExceptionHandler.java
src/main/resources/db/migration/V61__create_sheet_workbooks.sql
src/main/java/com/binhlaig/pos/auth/jwt/JwtAuthFilter.java
```

The pre-existing JwtAuthFilter Sheet path exclusion was inspected and retained. The Office filter is constructed inside its security chain, not registered as a Filter bean, so it is not also registered globally by Spring Boot. Existing POS token secrets, expiry, staff/subscription/session/refresh logic were not changed. No Redis library or Redis authentication implementation was found in this checkout; Sheet has no dependency on it. Unrelated Product edits and the earlier BusinessTypeAuthTest mock correction were preserved.

## Verified results (2026-12-01)

- Final `mvnw.cmd -q verify` with isolated Sheet PostgreSQL test variables: exit 0, 473 tests reported, 217 passed, 256 skipped, zero failures/errors. A clean build was also run during implementation; the final verify includes the last security-test corrections.
- All 13 Sheet tests passed: ten MVC/security/validation tests, one invalid-configuration fail-closed MVC test, and two PostgreSQL integration tests (Flyway V61, JSONB persistence, owner search/lifecycle and two real concurrent writers).
- Existing regression tests passed, including BusinessTypeAuthTest (6), BusinessTypeSecurityTest (7), FactoryBusinessTypeTest (8), and SessionConfigurationTest (2). Optional integration tests without their own environment variables remain skipped.
- PostgreSQL 16 ran in a disposable office-sheet-test container on localhost:55439. The container was removed after verification. All destructive test setup/cleanup stayed in its dedicated sheet_test database.
- Read-only queries against existing local pos_db/posdb confirmed sheet.workbooks and successful V61. No application data or migration history was modified.
- Docker Compose validation with `.env.example`: exit 0. Git diff whitespace check passed. Packaged artifact: target/pos-0.0.1-SNAPSHOT.jar. Build log: office-sheet-build.log; reports: target/surefire-reports.
- Remaining deployment/integration work: provision a dedicated random Office secret in both servers, integrate the Next.js bridge/client using this document, configure frontend CORS origins when needed, and explicitly release backend/frontend changes. These local files are not committed or pushed. No production deployment or live Next.js integration was performed.
- 256 tests remain skipped, including the opt-in whole-application smoke test: this run does not establish fresh full-migration-history startup or coverage of the skipped PostgreSQL paths. There are no remaining compilation or executed-test failures.


## Local frontend/backend JWT diagnosis (2026-12-01)

The live Office 401 was traced to absent Office key configuration in the running Java process. Next.js loaded its existing 32-byte key from .env.local; issuer and audience already matched the backend defaults. The backend had no Office variables and did not automatically load .env. No new key was generated.

application.yml now optionally imports `file:./.env.office[.properties]`, containing Office-only settings. The ignored local file reuses the frontend key. Run Java from this repository root, or provision the normal service/container environment. POS secret configuration and authentication filters were not changed. `.dockerignore` excludes secret environment files. `.env.office.example` is a placeholder-only template; never commit the real file.

Safe diagnostics require `OFFICE_JWT_DIAGNOSTICS=true` plus local/dev/office-local and are disabled with prod/production. They log only configuration availability, decoded key length, Sheet chain selection, UUID request ID, acceptance or an allowlisted validation failure category. Tokens, Authorization headers and credentials are not logged. Production responses remain generic.

Backend verify with JDK 21: passed; 476 reported tests, 218 passed, 258 skipped, no failures/errors. Added tests verify development diagnostic categories and production suppression. Skipped opt-in database tests were not claimed as executed.

Live read-only checks: no bearer 401; valid Office JWT 200 with the real empty metadata page; malformed claims/signature/expiry rejected with 401. Independent POS-key USER/STAFF/SUPER_ADMIN tokens cannot access Sheet; Office JWTs cannot access POS/Staff/Factory. Dedicated Sheet chain selection was confirmed from development headers/logs. PostgreSQL sheet.workbooks exists and Flyway V61 is successful. The Next.js proxy and actual dashboard both returned 200. No live workbook creation, upload or deletion was performed.

The local service was restarted from the successfully built executable JAR because Maven deleted its previous temporary argument file on shutdown. Existing .env POS settings were used unchanged, with the Office configuration added. No commit, push or production deployment was performed.
