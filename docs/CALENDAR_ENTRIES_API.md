# Calendar Entries API

This dedicated module persists calendar entries without changing tasks, timecards,
receipts, or importing browser localStorage. All calls require the existing validated
Bearer access token/session. Only USER accounts with ROLE_ADMIN (the existing owner
dashboard role) can use it. STAFF, USER cashiers, and SUPER_ADMIN are denied.

Shop and immutable creator account type/ID come from AccountPrincipal, never the
request body. Cross-shop IDs return 404 for GET, PUT, and DELETE. Assignee is unverified
display text and grants no permissions. Internal identity is not exposed in responses.

## Migration

V33 was the highest local migration; this feature adds V34__create_calendar_entries.sql.
Do not modify or rerun applied migrations manually. Flyway is enabled at application
startup and applies pending migrations, including V34, using the configured PostgreSQL
datasource. Configure SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME,
SPRING_DATASOURCE_PASSWORD, and the existing required JWT_SECRET, then start the backend:

```powershell
$env:JPA_DDL_AUTO = "validate"
.\mvnw.cmd spring-boot:run
```

Use the normal reviewed migration/release process for production. This implementation
was tested against disposable PostgreSQL only. The calendar table is created by SQL;
it does not require Hibernate schema generation. The migration includes shop/user
foreign keys, enum/date/time/version/title checks, date-range indexes, and a trigger
preventing changes to shop, creator identity, and created_at.

## Data contract

- Kinds: NOTE, DELIVERY, SHIFT, MAINTENANCE, PROMOTION, PAYMENT.
- Priorities: NORMAL, HIGH, matching the current Next.js calendar.
- Title: required, stripped of surrounding whitespace, maximum 200 characters.
- Note: optional, maximum 10,000 characters. Assignee: optional, trimmed, maximum 200.
- date and endDate: required ISO calendar dates (YYYY-MM-DD); endDate >= date.
- time and endTime: optional HH:mm, with no seconds or offset. Send null or omit for
  all-day entries; convert the frontend's empty time strings to null. A start time without an end time is supported. An end time requires
  a start time. If both exist, endDate/endTime must be strictly later than date/time.
- completed: required boolean. PUT replaces every editable field; it is not a patch.
- ID and version are JSON numbers; the frontend's existing string ID can be adapted
  using String(response.id). No identity/audit fields belong in writable DTOs.
- Shop wall-clock dates/times are stored as PostgreSQL DATE and TIME without timezone
  conversion, even with the repository's UTC JDBC setting. Audit values use Instant
  and serialize as ISO strings with Z (UTC); PostgreSQL precision is microseconds.

## Exact integration examples

Include `Authorization: Bearer <validated-access-token>` on every request and
`Content-Type: application/json` on POST/PUT.

POST /api/calendar/entries

```json
{
  "title": "Night shift",
  "note": "Inventory count",
  "kind": "SHIFT",
  "priority": "NORMAL",
  "date": "2026-10-10",
  "endDate": "2026-10-11",
  "time": "22:00",
  "endTime": "06:00",
  "assignee": "Aye",
  "completed": false
}
```

201 Created; Location: /api/calendar/entries/42. Example persisted response
(generated ID and audit timestamps vary):

```json
{
  "id": 42,
  "title": "Night shift",
  "note": "Inventory count",
  "kind": "SHIFT",
  "priority": "NORMAL",
  "date": "2026-10-10",
  "endDate": "2026-10-11",
  "time": "22:00",
  "endTime": "06:00",
  "assignee": "Aye",
  "completed": false,
  "version": 0,
  "createdAt": "2026-10-10T12:00:00Z",
  "updatedAt": "2026-10-10T12:00:00Z"
}
```

GET /api/calendar/entries/42 returns 200 with the same response object.

GET /api/calendar/entries?from=2026-10-11&to=2026-10-11 returns 200 with an array
containing that object. Both query dates are required and from <= to. The inclusive
predicate is date <= to AND endDate >= from, so multi-day entries are included.
The response contains every matching shop entry, with no pagination/truncation.
Order is date, time (all-day/null first), then ID.

PUT /api/calendar/entries/42

```json
{
  "title": "Night shift",
  "note": "Inventory count finished",
  "kind": "SHIFT",
  "priority": "HIGH",
  "date": "2026-10-10",
  "endDate": "2026-10-11",
  "time": "22:00",
  "endTime": "06:00",
  "assignee": "Aye",
  "completed": true,
  "version": 0
}
```

200 OK:

```json
{
  "id": 42,
  "title": "Night shift",
  "note": "Inventory count finished",
  "kind": "SHIFT",
  "priority": "HIGH",
  "date": "2026-10-10",
  "endDate": "2026-10-11",
  "time": "22:00",
  "endTime": "06:00",
  "assignee": "Aye",
  "completed": true,
  "version": 1,
  "createdAt": "2026-10-10T12:00:00Z",
  "updatedAt": "2026-10-10T13:00:00Z"
}
```

DELETE /api/calendar/entries/42?version=1 returns 204 No Content, with no body.

PUT requires the last-read version in the body; DELETE requires it in the query.
Missing/negative versions return 400. A stale version or an update/delete race
returns 409. Reload the entry and let the user reconcile edits; do not retry with
a newer version silently. Hibernate uses version predicates for UPDATE and DELETE,
and the service flushes before returning. Even an unchanged PUT advances the version.

Errors use the existing JSON envelope: timestamp, error, message, path. Validation
returns 400; missing/invalid authentication 401; disallowed accounts 403; missing or
cross-shop entries 404; version conflicts 409. Authentication token errors retain
their existing INVALID_TOKEN/TOKEN_EXPIRED codes.

Example stale-version response:

```json
{
  "timestamp": "2026-10-10T13:00:01Z",
  "error": "CONFLICT",
  "message": "Calendar entry changed; reload before retrying",
  "path": "/api/calendar/entries/42"
}
```

## Verification

API/controller/security tests:

```powershell
.\mvnw.cmd "-Dtest=CalendarEntryApiTest,CalendarEntrySecurityTest" test
```

PostgreSQL tests explicitly require a disposable database named calendar_test.
They create an isolated random schema, execute V34, validate the entity mapping
(ddl-auto=validate), test persistence/order/constraints, exercise concurrent updates
and versioned deletion, then drop that schema. No .env/application database URL is used.

```powershell
$env:CALENDAR_TEST_URL = "jdbc:postgresql://localhost:55434/calendar_test"
$env:CALENDAR_TEST_PASSWORD = "calendar_test"
.\mvnw.cmd "-Dtest=CalendarEntry*Test" test
.\mvnw.cmd "-Dtest=*Test,!PosApplicationTests" test
.\mvnw.cmd -DskipTests package
```

The broader command excludes the application's environment-dependent context smoke
test. Other preexisting PostgreSQL tests remain opt-in through their own variables.

V34 also has a Flyway upgrade test against a minimal V33 baseline. An attempted empty
database replay of all existing migrations failed at the preexisting V26 because
pos_receipts has no earlier table-creation migration. That historical baseline issue
was not changed by this feature; existing installations must already contain their
normal receipt tables. V34 itself and its entity mapping passed disposable database
verification independently.
