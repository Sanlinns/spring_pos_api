# Costing archive integration

Costing hard deletion remains available for unreferenced items and sheets, including
FINALIZED records. Referenced deletion is rejected with HTTP 409 and both `code` and
`error` set to `COSTING_REFERENCED`. Archive is a separate, explicit operation.
The UI action is **စာရင်းမှဖယ်သိမ်းမည်**, alongside the existing permanent-delete action.

## API

All endpoints require the existing authenticated Factory owner/admin USER session.
Shop and archive actor come from that session. Client identity fields are ignored.
Every archive request uses the current **sheet** version, including item archiving.

| Operation | URL | Body | Successful response |
|---|---|---|---|
| Archive item | `POST /api/factory/costings/{id}/items/{itemId}/archive` | `{"version":3}` | 200 canonical sheet, archived item excluded |
| Archive sheet | `POST /api/factory/costings/{id}/archive` | `{"version":3}` | 200 canonical sheet, `archived:true`, `items:[]` |
| Historical sheet | `GET /api/factory/costings/{id}?includeArchived=true` | none | 200 canonical sheet including archived items |
| Normal list | `GET /api/factory/costings` | none | Existing page contract, archived sheets excluded |
| Normal sheet | `GET /api/factory/costings/{id}` | none | Canonical sheet with archived items excluded |
| Delete item | `DELETE /api/factory/costings/{id}/items/{itemId}?version=3` | none | Existing canonical sheet if unreferenced; otherwise 409 |
| Delete sheet | `DELETE /api/factory/costings/{id}?version=3` | none | 204 if unreferenced; otherwise 409 |

Example failing deletion:

```http
DELETE /api/factory/costings/6/items/9?version=3
```

```json
{
  "timestamp": "2026-10-28T12:00:00Z",
  "error": "COSTING_REFERENCED",
  "code": "COSTING_REFERENCED",
  "message": "Costing is referenced by Receiving or stock history and cannot be permanently deleted. Use archive to hide it while preserving history.",
  "path": "/api/factory/costings/6/items/9"
}
```

The UI must recommend archiving on this code. A 409 is never interpreted as success
and never automatically triggers an archive.

Explicit item archive:

```http
POST /api/factory/costings/6/items/9/archive
Content-Type: application/json

{"version":3}
```

Example canonical response when this was the final visible item:

```json
{
  "id": 6,
  "title": "October products",
  "currencyCode": "MMK",
  "status": "FINALIZED",
  "calculationVersion": 1,
  "version": 4,
  "createdAt": "2026-10-27T10:00:00Z",
  "updatedAt": "2026-10-28T12:00:00Z",
  "finalizedAt": "2026-10-27T11:00:00Z",
  "items": [],
  "totals": {
    "includedItems": 0,
    "totalItems": 0,
    "packedCost": null,
    "revenue": null,
    "profit": null,
    "combinedMargin": null,
    "discountedRevenue": null,
    "discountedProfit": null,
    "discountedCombinedMargin": null
  },
  "archived": false,
  "archivedAt": null,
  "archivedByAccountId": null
}
```

The sheet remains active after an item archive. Remaining visible items keep their
original inputs, snapshots and image flags. Items in historical responses add
`archived`, `archivedAt` and `archivedByAccountId` to their existing DTO fields.
Historical photo URLs remain usable with the same authorization.

Whole-sheet archive, using the returned version:

```http
POST /api/factory/costings/6/archive
Content-Type: application/json

{"version":4}
```

Returns the same sheet shape with the next version, `archived:true`, the server's
`archivedAt` and authenticated `archivedByAccountId`, and `items:[]`.
Whole-sheet archive marks the parent; child rows and their individual metadata are
retained. The parent flag makes every child unavailable for NEW Receiving selection.

A repeat request with a stale version returns 409; reload before retrying. Repeating
an already completed archive with its current returned version is a no-op.
Missing/negative versions return 400, missing/foreign records 404, invalid sessions
401, and disallowed accounts/business types 403. Database details are not exposed.
An item archive on an already archived sheet is rejected as read-only.

## Storage and concurrency

`V51__factory_costing_archives.sql` adds archive metadata to the existing sheet and
item tables and replaces only their guard functions to permit metadata-only changes.
It does not remove FKs, cascade Receiving deletion, alter stock, or recalculate
FINALIZED snapshots. Archived items stay in the entity collection; there is no ORM
filter that could make orphan removal delete hidden historical rows.

All Costing mutations lock the shop, then the sheet. Receiving uses that shop lock
and/or a shared sheet lock. Deletion checks all current direct historical references
before mutation; database FKs remain the last safeguard. A caught SQLSTATE 23503 is
translated and thrown immediately, leaving the failed transaction to roll back.
Photo cleanup executes only after a successful physical-delete commit.

The small `factory_costing_archive_versions` journal records archive-only sheet
versions. Existing draft Receivings may cross exactly those revisions at confirmation;
unrelated source changes still conflict. Their frozen snapshots and original source
versions remain unchanged. There is no restore endpoint in this scope.

## Files changed in this task

- CostingSheet.java / CostingItem.java: archive state, timestamp, authenticated actor.
- CostingDtos.java: canonical archive metadata, including historical item responses.
- CostingRepository.java: active-sheet search, locks, reference checks and archive revision journal.
- CostingService.java: explicit archive operations, preserved hard deletion, filtered normal responses,
  historical opt-in reads, and safe draft editing/copying around archived items.
- CostingController.java: archive routes and historical query parameter.
- CostingReferencedException.java / CostingExceptionHandler.java: specific 409 code and sanitized errors.
- ReceivingService.java / RawCostingSourceService.java: reject archived new sources while keeping
  existing draft confirmation valid across archive-only revisions.
- V51__factory_costing_archives.sql: additive schema and finalized archive guards.
- CostingServiceTest.java / CostingArchiveSelectionTest.java: API, authorization, archive, reference,
  source selection, rollback cleanup and unchanged snapshots/photos.
- ReceivingPostgresTest.java: opt-in real database archive/history and Receiving/deletion races.
- CostingPostgresTest.java / DispatchMigrationPostgresTest.java: migration expectations for V51
  and a fixed target for the existing V48-to-V49 regression test.
- PosApplicationTests.java: require an explicitly named disposable application database.
- Frontend components/factory/costing-product-delete.tsx: separate archive dialogs for item and
  sheet, preserved delete UI, and loading lock release on errors.
- Frontend lib/costing-api.ts: specific error-code parsing and sheet archive metadata types.
- Frontend app/api/factory/costings/[[...path]]/route.ts: forward archive routes and historical flag.

Existing edits in CostingService.java and the frontend component were preserved.
Warehouse changes from the preceding task remain in place. No push or deployment.

## Installation and local verification (Windows, PostgreSQL 16)

Normally V51 installs through the application's existing Flyway startup. Keep all
previous migrations unchanged; do not repair, clean, reset, or manually remove data.
Test first in a dedicated disposable database. Docker is not required.

From `backend_spring_boot/spring_pos_api`:

```powershell
.\mvnw.cmd test

# Create a NEW disposable database using PostgreSQL's bin directory or PATH.
createdb -U postgres costing_test
$env:COSTING_TEST_URL='jdbc:postgresql://localhost:5432/costing_test'
$env:COSTING_TEST_PASSWORD='<disposable test database password>'
.\mvnw.cmd '-Dtest=CostingPostgresTest,ReceivingPostgresTest,DispatchMigrationPostgresTest' test
```

These integration tests require the `costing_test` database name, create isolated
UUID schemas, and remove only their test schemas afterward. Do not point them at
posdb or use live application datasource variables.

The whole-application smoke test now requires `APPLICATION_TEST_URL` ending in
`/pos_application_test` plus optional `APPLICATION_TEST_USER` and
`APPLICATION_TEST_PASSWORD`. Its JWT test configuration must also be supplied if
running that optional test. It no longer runs against the default application URL.

From `web_dashboard/pos-web-dashboard`:

```powershell
node node_modules/typescript/bin/tsc --noEmit --incremental false
```

## Verification incident

During initial full-suite verification on 2026-10-28, the pre-existing unguarded
PosApplicationTests connected to `jdbc:postgresql://localhost:5432/posdb` and applied
V51 to public before failing because JWT_SECRET was missing. This was an unintended
live schema mutation contrary to the task instruction. The log records successful
application at 20:23:49 Asia/Tokyo in `target/costing-archive-test-run.log`.
The migration adds archive metadata and a revision table and replaces the Costing
guards; it contains no historical deletions or foreign-key removals. No rollback,
repair, or additional live database operations were attempted. V51 was left unchanged
after application. The context test is now explicitly gated to a disposable database.

The opt-in CostingArchiveMigrationPostgresTest also checks V50-to-V51 upgrades preserve stock/history, prior Flyway checksums and existing FK definitions, and that finalized item archive metadata changes remain possible without generic editing. Include it in the dedicated integration test command above.

## Test results

- Guarded full Maven suite: 365 tests reported, 189 passed, 176 skipped, zero failures/errors.
- Focused Costing/source-selection regression tests rerun successfully after the final version-validation fix.
- Frontend TypeScript: `node node_modules/typescript/bin/tsc --noEmit --incremental false` passed.
- `git diff --check` passed in both repositories (only Windows line-ending notices).
- PostgreSQL integration/migration/concurrency tests were compiled but skipped because COSTING_TEST_URL was not configured. The warehouse integration and optional application smoke test were also skipped. Actual archive/history preservation and races therefore still need a disposable PostgreSQL test run.
- Browser interaction/end-to-end UI tests were not run; no frontend test runner is configured in package.json.
- The initial unguarded full-suite attempt failed on missing JWT_SECRET after applying V51 to posdb, as recorded above; this was not a successful isolated database test.
