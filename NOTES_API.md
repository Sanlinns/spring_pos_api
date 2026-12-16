# Binhlaig Shop Notes API

Base URL: existing Spring Boot origin, `/api/notes`. All bodies are UTF-8 JSON.
Successful responses are plain objects or arrays, with no `data` envelope.

## Authentication and privacy

Send `Authorization: Bearer <existing POS access JWT>` on every request. Both USER and
STAFF sessions work, subject to the existing JWT, persistent session, account status,
shop status and subscription checks. Login and refresh behavior is unchanged.
Ownership is always taken from `AccountPrincipal.require(authentication)`:
`shopId + accountType + accountId`. USER 1 and STAFF 1 are separate owners, even
within one shop. Missing and foreign notes both return the same 404 response.
Client ownership fields are rejected as unsupported request fields.

Responses carry `Cache-Control: no-store, private` (Spring Security also prevents
caching of authentication failures). Never cache note data in shared frontend caches.
Markdown is stored as text and is neither executed nor rendered on the backend.
Sanitize any rendered Markdown in the frontend.

## Note response

```ts
type Note = {
  id: string;
  title: string;
  content: string;
  createdAt: number;
  updatedAt: number;
  revision: number;
  source: 'PRIVATE' | 'PUBLIC_SHARE';
  submittedBy: string | null;
  submittedAt: number | null;
  shareLinkId: string | null;
};
```

IDs are server-generated UUIDs. Timestamps are server-generated Unix epoch
milliseconds (`Instant.toEpochMilli()`), not ISO strings. Revision starts at zero.
Titles may be duplicated. Lists sort by updatedAt descending, then UUID descending
for ties. All notes are returned; search can filter them in the frontend.

## Endpoints and exact example bodies

The IDs and timestamps below are illustrative server-generated values.

### POST /api/notes

```json
{"title":"  Spring Boot Notes  ","content":"# Spring Boot\n\nMy notes"}
```

201 Created, with `Location: /api/notes/f5c401c7-1d82-4f48-9505-cff47d994503`:

```json
{"id":"f5c401c7-1d82-4f48-9505-cff47d994503","title":"Spring Boot Notes","content":"# Spring Boot\n\nMy notes","createdAt":1797408000000,"updatedAt":1797408000000,"revision":0,"source":"PRIVATE","submittedBy":null,"submittedAt":null,"shareLinkId":null}
```

Content may be omitted on creation, in which case it defaults to `""`.
`{"title":"New note","content":""}` also creates a valid empty note.

### GET /api/notes

No request body. 200 OK:

```json
[{"id":"f5c401c7-1d82-4f48-9505-cff47d994503","title":"Spring Boot Notes","content":"# Spring Boot\n\nMy notes","createdAt":1797408000000,"updatedAt":1797408000000,"revision":0,"source":"PRIVATE","submittedBy":null,"submittedAt":null,"shareLinkId":null}]
```

Returns `[]` when the account has no notes.

### GET /api/notes/{id}

For `/api/notes/f5c401c7-1d82-4f48-9505-cff47d994503`, 200 OK:

```json
{"id":"f5c401c7-1d82-4f48-9505-cff47d994503","title":"Spring Boot Notes","content":"# Spring Boot\n\nMy notes","createdAt":1797408000000,"updatedAt":1797408000000,"revision":0,"source":"PRIVATE","submittedBy":null,"submittedAt":null,"shareLinkId":null}
```

### PATCH /api/notes/{id}

Content-only request:

```json
{"content":"Updated note content","revision":0}
```

Title-only request (preserves all existing content):

```json
{"title":"Updated Title","revision":0}
```

Full request:

```json
{"title":"Updated Title","content":"Updated note content","revision":0}
```

For the full request, 200 OK:

```json
{"id":"f5c401c7-1d82-4f48-9505-cff47d994503","title":"Updated Title","content":"Updated note content","createdAt":1797408000000,"updatedAt":1797408060000,"revision":1,"source":"PRIVATE","submittedBy":null,"submittedAt":null,"shareLinkId":null}
```

These are alternatives using the same original revision, not three sequential
requests. Each successful PATCH advances revision exactly once, including an
identical autosave. At least one of title/content must be submitted. Omitted
fields are preserved; `"content":""` intentionally clears content; null does not.

### DELETE /api/notes/{id}?revision=1

No request body. 200 OK:

```json
{"ok":true,"id":"f5c401c7-1d82-4f48-9505-cff47d994503"}
```

The last note can be deleted. Deleting an absent/foreign note returns 404.

## Validation

- Title: required on create; text, stripped of leading/trailing Java Unicode
  whitespace, nonblank, at most 160 Unicode code points; no U+0000.
- Content: text, at most 100000 Unicode code points; empty allowed; explicitly
  submitted null and U+0000 rejected. Whitespace, line endings, Markdown, code,
  Myanmar, Japanese, English and emoji are preserved exactly.
- PATCH revision: required JSON integer, nonnegative and within signed BIGINT range.
  Numeric strings, fractions and null are rejected.
- DELETE revision: required nonnegative decimal integer query parameter within
  signed BIGINT range.
- IDs must use the full standard UUID form (uppercase is accepted).
- Malformed JSON, non-object bodies and unknown properties are rejected with 400.

## Errors

The existing global error envelope is retained. Example conflict (409):

```json
{"timestamp":"2026-12-16T00:00:00Z","status":409,"code":"NOTE_VERSION_CONFLICT","error":"NOTE_VERSION_CONFLICT","message":"This note was updated on another device.","path":"/api/notes/f5c401c7-1d82-4f48-9505-cff47d994503"}
```

Authentication failures may use the smaller security-filter envelope:

```json
{"status":401,"code":"UNAUTHORIZED","message":"Authentication required"}
```

| HTTP | Code | Meaning |
| --- | --- | --- |
| 400 | NOTE_INVALID_TITLE | Missing, blank, null, invalid or oversized title |
| 400 | NOTE_CONTENT_TOO_LONG | Content exceeds the limit |
| 400 | NOTE_INVALID_CONTENT | Content is null, non-text or contains U+0000 |
| 400 | NOTE_INVALID_REVISION | Missing, negative or invalid revision |
| 400 | NOTE_INVALID_ID | Invalid UUID |
| 400 | NOTE_INVALID_REQUEST | Malformed body, unknown fields or no editable fields |
| 401 | UNAUTHORIZED | Missing or invalid validated account session |
| 403 | FORBIDDEN | Existing authorization rules deny the request |
| 404 | NOTE_NOT_FOUND | Note absent or owned by another account/shop |
| 409 | NOTE_VERSION_CONFLICT | Stale PATCH/DELETE or concurrent write |
| 500 | NOTE_INTERNAL_ERROR | Unexpected note operation failure |

Errors never include note contents, SQL details, credentials or stack traces.

## Autosave integration with Next.js

Keep the existing `getPOSSession()`, `springRequest()` and `verifyPOSOrigin()`
flow. Forward the existing access JWT. Send `Content-Type: application/json` for
POST/PATCH and disable fetch caching (`cache: 'no-store'`). Keep mutation origin
verification in the Next.js server routes. No frontend repository was changed.

Debounce about 400 ms. Serialize saves per note: take revision from the most recent
successful response and replace local server metadata with that complete response.
If edits arrive during an in-flight save, queue the latest draft, then send it with
the returned revision. A quick message composer should append to the current local
content and PATCH the complete content string with the current revision.

On 409, preserve the unsaved draft, fetch the latest note, and let the user reconcile
changes. Do not blindly retry stale content with a newly fetched revision: that can
overwrite another tab's edits. Send the latest revision when deleting, too.

JPA `@Version` emits an atomic version predicate on both UPDATE and entity DELETE;
transactional service methods flush before returning. Database races roll back and
map to 409. No in-memory persistence is used.

## Database and migration

Migration: `src/main/resources/db/migration/V75__create_shop_account_notes.sql`.
V74 was the previous latest version. Existing migrations and business tables are
unchanged. Flyway creates the following table on the next configured startup:

| Column | PostgreSQL type | Constraints/default |
| --- | --- | --- |
| id | UUID | primary key |
| shop_id | BIGINT | not null, references shops(id) |
| account_type | VARCHAR(20) | not null, USER or STAFF |
| account_id | BIGINT | not null |
| title | VARCHAR(160) | not null, nonblank |
| content | TEXT | not null, default '', length <= 100000 |
| revision | BIGINT | not null, default 0, >= 0 |
| created_at | TIMESTAMPTZ | not null |
| updated_at | TIMESTAMPTZ | not null |

Composite index: `(shop_id, account_type, account_id, updated_at DESC, id DESC)`;
its leading column indexes shop lookups. Additional indexes cover account_type,
account_id and updated_at DESC. Polymorphic USER/STAFF ownership deliberately does
not use a foreign key to just one account table. Use a UTF-8 PostgreSQL database.

## Start and test

From `spring_pos_api`, use Java 21 and the existing environment configuration:
`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`,
`APP_JWT_SECRET` (or existing `JWT_SECRET`) and the existing Sheet encryption keys
and other required application settings. Keep `JPA_DDL_AUTO=none` or `validate`;
Flyway owns schema updates. Do not use create/create-drop.

The base configuration imports `.env.office`, not `.env`. Have the IDE/process
supply your existing `.env` values as environment variables, as in your usual
startup configuration. This change does not load or change your credentials.

```powershell
.\mvnw.cmd spring-boot:run
# Or after packaging:
java -jar target/pos-0.0.1-SNAPSHOT.jar
```

The default port is 8080 (`SERVER_PORT` overrides it). Existing CORS settings apply.

API tests use mocked repositories. PostgreSQL tests require an explicit disposable
database ending in `/notes_test`; each run creates a random schema and cleans only
that schema. They are skipped if NOTES_TEST_URL is absent.

```powershell
$env:NOTES_TEST_URL='jdbc:postgresql://localhost:55475/notes_test'
$env:NOTES_TEST_PASSWORD='notes_test_only'
.\mvnw.cmd test
.\mvnw.cmd clean package
```

For an isolated local test database, create it with:

```powershell
docker run --detach --name pos-notes-api-test --publish 127.0.0.1:55475:5432 --env POSTGRES_DB=notes_test --env POSTGRES_PASSWORD=notes_test_only postgres:16-alpine
# After all tests finish:
docker rm --force --volumes pos-notes-api-test
```

Never point integration test variables at production data. Other modules' optional
PostgreSQL tests use their own opt-in variables and remain skipped unless configured.

## Files

New production files under `src/main/java/com/binhlaig/pos/notes/`:
`Note.java`, `NoteRepository.java`, `NoteService.java`, `NoteController.java`,
`NoteException.java`, `NoteSecurity.java`, `dto/CreateNoteRequest.java`,
`dto/UpdateNoteRequest.java`, `dto/NoteResponse.java`.

Other new files: this document, the V75 migration, and
`src/test/java/com/binhlaig/pos/notes/NoteApiTest.java` and `NotePostgresTest.java`.

Modified existing files: `common/GlobalExceptionHandler.java`,
`config/SecurityConfig.java`, `auth/jwt/JwtAuthFilter.java` under the existing base
package. Changes to security only format note authentication errors; existing
authentication, refresh, CORS and access rules remain in force.

## Verification results (2026-12-16)

- `.\mvnw.cmd test`: BUILD SUCCESS, 856 tests, 0 failures, 0 errors,
  347 skipped before the final two boundary/autosave tests were added.
- Final `.\mvnw.cmd clean package`: BUILD SUCCESS, 858 tests,
  0 failures, 0 errors, 347 skipped; 511 tests executed.
- All 27 Notes tests executed: 23 API cases and 4 PostgreSQL tests.
- PostgreSQL 16.15 ran in a disposable Docker container on localhost:55475;
  no application datasource or production credentials were used.
- Hibernate validated the entity against V75 SQL; Flyway successfully upgraded
  a disposable baseline-V74 schema to V75, preserved its shops row and performed
  an idempotent second migrate. Actual concurrent update/delete transactions
  rejected stale revisions at the database level.
- Other modules' 347 optional tests were skipped according to their existing
  opt-in conditions, so this run does not claim to verify those integrations.
- `git diff --check` passed. No known remaining Notes implementation issues.
- No commit, push, production deployment or production migration was performed.

## Diagnosed `/api/notes` 404 and runtime repair

The local backend inspected on 2026-12-16 was an old `spring-boot:run` process:
PID 29144 started at 18:57, whereas the Notes classes were compiled at 19:36.
The JVM class-hierarchy check showed no loaded `NoteController`. The local
application database was at Flyway V74 and `shop_account_notes` did not exist.
The generic `NOT_FOUND` / `Resource not found` response is generated by the
existing `GlobalExceptionHandler.handleNoResource` for an unmapped resource;
it is different from Notes' `NOTE_NOT_FOUND` for a nonexistent/private note ID.

The source mapping and component scan were already correct:
`PosApplication` scans `com.binhlaig.pos`, including `com.binhlaig.pos.notes`.
No additional controller, scan configuration, authentication bypass or security
rule is required. Recompiling files does not refresh a running Spring context's
registered mappings. The process must restart with the newly built artifact.
Also ensure any Git-based release includes the new Notes files and V75 migration;
uncommitted/untracked workspace files are not present in the remote repository.

`NoteApplicationIntegrationTest` starts the actual `PosApplication`, without
explicitly importing `NoteController`, and checks all five mappings, authenticated
USER/STAFF empty lists returning HTTP 200 with `[]`, missing-note 404 codes,
anonymous 401 responses and Flyway V75/table creation. It uses only a disposable
`notes_test` database and a random schema, with a minimal V74 shops baseline.
The existing Notes persistence tests cover ownership and atomic revision checks.

A fresh replay of all historical migrations encountered an existing V26 dependency
on `pos_receipts`, which is not created by the earlier migration files. This is
unrelated to Notes and was not changed. The integration test therefore verifies
the supported V74-to-V75 upgrade rather than claiming a fresh legacy database
can be initialized from these migrations alone.

For future local restarts, stop the existing backend in its terminal/IDE, then:

```powershell
# From spring_pos_api, with the existing .env values supplied to the process:
.\mvnw.cmd clean package
java -jar target/pos-0.0.1-SNAPSHOT.jar
# Alternatively use .\mvnw.cmd spring-boot:run after stopping the old process.
```

Do not run a second backend on the same port. Flyway applies V75 automatically
before Hibernate validates the new notes entity. No database reset is needed.
For an existing Docker deployment, rebuilding the JAR on the host is insufficient:
rebuild and recreate only its API container using the normal deployment workflow.
Do not delete the database volume.

### Runtime repair verification (2026-12-16, 19:55 JST)

- Rebuilt the executable JAR and replaced the stale local Maven-launched backend
  with `java -jar target/pos-0.0.1-SNAPSHOT.jar`, using the existing local `.env`
  settings and `ddl-auto=validate`. The backend is running on port 8080 (PID 5952
  at verification time). Runtime output is in ignored `notes-backend-runtime.log`
  and `notes-backend-runtime-error.log` files.
- Confirmed the new JVM has loaded `com.binhlaig.pos.notes.NoteController`.
- Confirmed the actual local application database now records successful Flyway
  V75 and contains `shop_account_notes`. Only the additive V75 migration ran.
- An unauthenticated live GET returned HTTP 401 with
  `{"status":401,"code":"UNAUTHORIZED","message":"Authentication required"}`.
  No live user's JWT or private notes were read to perform this check.
- Authenticated USER and STAFF GET requests returned HTTP 200 and `[]` in the
  real-application integration tests against isolated PostgreSQL.
- Both `.\mvnw.cmd test` and `.\mvnw.cmd clean package` passed: 862 tests,
  0 failures, 0 errors, 347 optional tests skipped (515 executed).
  All 31 Notes tests ran, including the four new full-application tests.
- Added `src/test/java/com/binhlaig/pos/notes/NoteApplicationIntegrationTest.java`;
  updated this document. Existing Notes production mappings and security policies
  required no further changes. No frontend, unrelated business module, login or
  refresh changes were made for this repair.
- The disposable test container was removed after verification. The application
  database container and its persistent data were retained. No commit or push
  was performed; any remote environment still needs its normal release workflow.

## Public submission provenance

The authenticated Note response now also includes source, submittedBy, submittedAt
and shareLinkId. Existing/private notes use PRIVATE and null submission metadata.
Public submissions are new private notes owned by the share-link creator; they
appear in the same updatedAt-descending list. Ordinary PATCH cannot alter these
server-assigned provenance fields. See NOTES_PUBLIC_SHARE_API.md for owner-only
share management and the two anonymous submission-only POST endpoints.
