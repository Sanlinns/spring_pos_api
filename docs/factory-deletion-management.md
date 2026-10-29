# Factory deletion management

Factory ADMIN USER sessions may preview and permanently delete eligible records.
Shop ID and actor ID always come from the validated principal, never request data.
The new management routes are additive. Existing Costing deletion responses,
Packing product DELETE, Packing Order cancel/soft-delete, and warehouse stock
archive routes retain their contracts. V50 stock visibility, V51 Costing archives,
V52 order soft deletion and the new V55 Packing visibility are separate concepts.

## Dependency graph and audit findings

Arrows mean an operational dependency on the source record, not a cascade rule.

```mermaid
flowchart TD
  W[Warehouse] --> L[Locations]
  L --> R[Finished / Bulk Receiving]
  L --> RR[Raw Receiving and lots]
  C[Costing sheet] --> CI[Costing items]
  CI --> R
  CI --> RM[Raw costing mappings]
  C --> RB[Raw receiving batches / trip expenses]
  RM --> RR
  RB --> RR
  R --> BM[Bulk receipt details and movements]
  BM --> BB[Bulk balances]
  R --> FM[Finished receipt movements]
  FM --> FB[Finished balances]
  R --> P[Production source receiving FK]
  BB --> PC[Recorded Production consumption]
  P --> PC
  P --> PO[Recorded Production output]
  PO --> FB
  FB --> PK[Packing product stock identity / view]
  PK --> O[Order documents and reservations]
  O --> D[Dispatch lines / immutable movements]
  P --> D
  FB --> POS[POS mappings]
  R --> POS
  P --> POS
  POS --> S[Immutable sales / POS receipt history]
  S --> PAY[Retained receipt / payment history]
  RR --> RL[Raw lots / balances / immutable movements]
  W -. visibility metadata .-> WA[V50 warehouse stock archives]
  CI -. visibility metadata .-> CA[V51 Costing archives]
  O -. soft deletion .-> OS[V52 Packing Order history]
  PK -. visibility metadata .-> PA[V55 Packing product archives]
  P -. permanent deletion snapshot .-> A[Immutable V53 / V54 audit]
  R -. permanent deletion snapshot .-> A
  CI -. permanent deletion snapshot .-> A
  W -. permanent deletion snapshot .-> A
```

Packing products are aggregates of confirmed Production rows at the exact
(shop, item, source version, warehouse, location, normalized batch) stock key.
`factory_packing_stock` is not a product table. V55 retains the complete view as
`factory_packing_stock_all` and gives the original name to the active view.
No operation deletes from a view.

Production consumes Bulk base quantities recorded in
`factory_production_consumptions`, rather than `factory_raw_balances` lots.
The latter belong to the separate raw-material receiving workflow. No new raw
material receiving deletion is exposed: its lot, costing-reference and financial
batch history remains protected by the existing immutable guards.

Warehouse deletion considers both raw and finished/bulk references, even zero
balances, plus order JSON, reservations, dispatch and archive identities. Costing
references include receiving, production, balances, raw mappings, financial
batches, order document/import JSON and retained deletion snapshots. Thus removing
an erroneous receipt or Production does not make its used financial Costing
history eligible for deletion.

## Unified preview and DELETE routes

| Module segment | ID |
| --- | --- |
| `warehouses` | Warehouse ID; includes its eligible empty locations |
| `locations` | Location ID; parent warehouse remains |
| `receivings` | Finished/Bulk Receiving ID |
| `costings` | Costing sheet ID, including its eligible items |
| `costing-items` | Costing item ID; version belongs to its parent sheet |
| `productions` | Production ID; other contributing Productions remain |
| `packing-products` | Costing item ID; complete stock key is also required |

For each segment above:

```http
GET /api/factory/deletions/{module}/{id}/eligibility
DELETE /api/factory/deletions/{module}/{id}
```

Example preview:

```http
GET /api/factory/deletions/receivings/52/eligibility
```

```json
{
  "allowed": true,
  "module": "receivings",
  "id": 52,
  "version": 1,
  "records": {
    "factory_receivings": [52],
    "factory_bulk_receipt_details": [],
    "factory_finished_movements": [52],
    "factory_finished_balances": [{"item_id":31,"batch":"FG-A"}]
  },
  "inventory": [{"table":"factory_finished_balances","before":10,"delta":-10,"after":0,"itemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A"}]
}
```

The balance entry contains its full identifying metadata. Movement/detail IDs
in a preview refer to their receiving or production parent, as indicated by the
table. For blocked previews HTTP 200 returns `allowed:false`, a specific `code`,
`message`, target module/ID, empty `records` and `inventory`: no deletion or
inventory change is authorized. Unknown/foreign records return 404. Preview does
not create audit rows, adjust inventory, allocate deletion audit sequence IDs,
or perform and roll back a simulated deletion. It can briefly acquire the same
transactional locks as DELETE. DELETE independently repeats every validation.

All unified DELETE requests:

```json
{
  "version": 1,
  "requestId": "332d1264-45b2-41da-a3e1-30ea1d14ac91",
  "reason": "Unused receipt entered in error"
}
```

`version` is required and nonnegative. Obtain the current version from preview.
Warehouse and Location versions are also returned by their existing list APIs;
place updates increment versions and location changes invalidate the parent
Warehouse version. `reason` is optional and at most 1000 characters. `requestId`
is a required UUID. Repeating the exact successful actor/tenant/payload/UUID
returns the original committed result. Reusing the UUID for a different payload
or actor returns `IDEMPOTENCY_CONFLICT`. A new request UUID after deletion gets
404. Authorization is repeated even for cached responses.

Success is HTTP 200 after commit:

```json
{"deleted":true,"module":"receivings","id":52,"auditId":103}
```

Packing deletion keeps the V53 success identity fields; confirmed Production
also returns its affected Packing identity. Audit IDs may therefore refer to the
module audit, while Packing has its existing dedicated V53 audit.

### Packing preview / deletion

```http
GET /api/factory/deletions/packing-products/31/eligibility?costingSheetId=12&sourceVersion=2&warehouseId=4&locationId=9&batch=FG-A
```

Preview returns the complete current `identity`, including required Production
IDs/versions, `records`, and `inventory` with `finishedBefore`,
`finishedReduction`, `finishedAfter` and original Bulk batch reversals. This
identity includes archived products, which can still be assessed for deletion.

```http
DELETE /api/factory/deletions/packing-products/31
```

```json
{
  "version": 0,
  "requestId": "ca1ff967-ae7d-49ec-8dbd-e28d21fb81ba",
  "reason": "Unused run",
  "key": {
    "costingSheetId":12,"costingItemId":31,"sourceVersion":2,
    "warehouseId":4,"locationId":9,"batch":"FG-A",
    "productions":[{"id":101,"version":1},{"id":102,"version":1}]
  }
}
```

For aggregate Packing deletion, the outer version is conventionally 0; the
complete `productions` set and each Production version provide optimistic
concurrency. `sourceVersion` is immutable Costing source identity, not the current
Costing revision. At most 1000 contributing Productions are accepted. The ID in
the URL is authoritative. The original `DELETE /api/factory/packing/products`
with its V53 request and response still works; it retains its previous 404 on
repeated deletion, without requiring a request UUID.

## Eligibility and inventory rules

- Warehouse / Location: no live stock, source document, raw lot, reservation,
  dispatch, historical order JSON or warehouse archive requires the identity.
  Locations are explicitly removed only after validation; no cascade is used.
- Receiving: unused DRAFT/CANCELLED records with no movement/dependency can be
  removed. A confirmed Finished/Bulk receipt requires the exact original
  movement, matching metadata and the full original unused balance. Any
  Production at its input/output key, POS mapping/sale, order/reservation,
  warehouse archive or another receipt sharing its stock key blocks removal.
  Reversal removes only the receipt's recorded inventory and immutable movement,
  with a full receipt/details/movement/balance snapshot in audit. Purchase cost
  metadata is retained in audit; payment/sale/financial batch history is never
  deleted. Short, excess or incompatible balances return 409.
- Costing: unused sheets/items can be permanently removed, including finalized
  but never-used records. Any operational/financial reference or retained used
  deletion snapshot blocks deletion. Legacy Costing delete and item-removal
  workflows also create immutable audit snapshots; existing image cleanup runs
  after commit. Unified Costing deletion does the same cleanup after commit.
- Production: unused DRAFT/CANCELLED rows with no movements/references can be
  removed without stock changes. Confirmed output requires zero irreversible
  waste, exact output/consumption records, reconciled finished and Bulk balances,
  and no retained orders, reservations, dispatch, POS mapping/sale, shared
  Receiving or warehouse archive. A selected confirmed Production can be removed
  from a shared stock key: only its output is subtracted and its exact recorded
  consumption restored. Remaining Production/output/consumption rows and stock
  stay intact. Any sale/mapping on the shared key blocks attribution-based
  deletion, even if it references a different contributing Production.
- Packing: aggregate hard deletion retains every V53 historical dependency check,
  particularly `PACKING_PRODUCT_DISPATCHED` and `PACKING_PRODUCT_SOLD`. It removes
  all contributing confirmed runs and the balance only when genuinely eligible.
  Current finished quantity is never used to infer historic Bulk consumption.

Neither deletion path credits destroyed waste as usable Bulk inventory. These
are administrative reversals of unused erroneous records, not physical
recycling, stock-loss adjustments, or customer returns. Existing idempotency
records remain historical evidence and cannot recreate deleted sources.

## Packing archive and restore

Products with sale/dispatch/order history can be removed from active Packing
lists without deleting their stock or business records:

```http
POST /api/factory/deletions/packing-products/31/archive
POST /api/factory/deletions/packing-products/31/restore
GET /api/factory/deletions/packing-products/archives
```

POST bodies use the full key and Production versions from Packing preview or
product listing, and a required nonblank reason (maximum 1000 characters):

```json
{
  "version":0,
  "reason":"Retain dispatch history but remove from active selection",
  "key":{
    "costingSheetId":12,"costingItemId":31,"sourceVersion":2,
    "warehouseId":4,"locationId":9,"batch":"FG-A",
    "productions":[{"id":101,"version":1}]
  }
}
```

Here `version` is the **archive version**, initially 0. Archive returns:

```json
{"archived":true,"archiveVersion":1,"identity":{"costingItemId":31},"auditId":104}
```

`identity` contains the full accepted key. Restore the same key using version 1;
response has `archived:false, archiveVersion:2`. The archive list returns the
complete archived stock identities, reasons, actor IDs, version, update time,
sheet ID, barcode and product name. A second identical transition retry with
its previous version returns the current result without adding audit history.
Changed versions/Production sets return 409. Returning to an earlier state
requires the current version, preventing stale retries from undoing it.

Archive filters existing Packing product lists and barcode lookup. Existing
order confirmation/repricing/cancellation and dispatch/POS stock workflows
retain access to their source records. New order lines cannot select an archived
product; existing accepted order lines can still resolve it. Restore makes it
selectable again. Archive never releases reservations or changes quantities.
ARCHIVE/RESTORE events are immutable audited operations and publish stock
revision events. Deletion of the last Production removes its visibility marker,
while the event audit remains, so future products reusing a key are not hidden.

## Errors, privileges and concurrency

Errors return `{ "code":"...", "message":"..." }` on the new management routes.
HTTP 400: `INVALID_REQUEST` (including unknown module/invalid IDs/body/version).
HTTP 401/403: missing validated session / Factory ADMIN authorization.
HTTP 404: `RECORD_NOT_FOUND` (also other-tenant identities).
HTTP 500: `INTERNAL_ERROR`; no SQL text, tokens or internal exception is exposed.

HTTP 409 codes:

| Code | Refusal |
| --- | --- |
| `WAREHOUSE_REFERENCED` | Warehouse/Location operational or historical reference |
| `RECEIVING_REFERENCED` | Source used by Production, order, POS or archive |
| `RECEIVING_SHARED_STOCK` | Another receipt shares the stock identity |
| `COSTING_REFERENCED` | Retained operational/financial source or used audit |
| `PRODUCTION_REFERENCED` | Nonconfirmed Production unexpectedly has dependents |
| `PACKING_PRODUCT_REFERENCED` | Order/reservation history, even released/cancelled |
| `PACKING_PRODUCT_DISPATCHED` | Immutable dispatch history |
| `PACKING_PRODUCT_SOLD` | Immutable POS sale history |
| `PACKING_PRODUCT_IMMUTABLE_DEPENDENCY` | Mapping, waste, Receiving, archive or incompatible Production |
| `PACKING_PRODUCT_STOCK_CONFLICT` / `STOCK_CONFLICT` | Missing/mismatched ledger or concurrent stock operation |
| `IMMUTABLE_DEPENDENCY` | Foreign-key dependency or missing matching audit |
| `STALE_VERSION` | Reload version or full Production set |
| `IDEMPOTENCY_CONFLICT` | UUID reused with a different actor/payload |

All operations use a Spring transaction and tenant advisory transaction lock.
Parent rows and child rows are locked consistently; Production reversal locks
Production IDs, sorted Bulk keys, then the finished key, matching existing
production/checkout conventions under the shared shop boundary. Any SQL,
constraint or deferred commit failure rolls back stock, source rows, events,
audit, retry records and private scopes. Success is serialized only after commit.

V54 introduces `factory_deletion_audit`, `factory_deletion_retries` and a private,
transaction/backend/tenant/receipt-specific scope. Production continues using
V53's exact Production scope. No caller-set bypass flag exists. Ordinary
immutable UPDATE/DELETE protections remain; Warehouse, Location and Costing
DELETE additionally require a matching immutable full-row audit in the same
transaction/backend. Audit UPDATE/DELETE/TRUNCATE are rejected. Receipt and
Production audit snapshots include the removed ledger data.

Run migrations as a trusted owner and the backend as a separate non-owner,
non-superuser role without schema CREATE or membership in the migration role.
Do not grant blanket writes on the scope, audit, retry or archive tables. Owner
and superuser DDL permissions are administrative and must not be exposed to
ordinary application queries. The shared backend role is trusted to supply the
authenticated actor/tenant; functions independently check persisted membership,
ADMIN role and Factory type. All SECURITY DEFINER entry points pin pg_catalog,
the trusted application schema and pg_temp last to prevent object shadowing.

Grant the runtime role only the required entry points (substitute deployment
schema and role names):

```sql
GRANT EXECUTE ON FUNCTION app_schema.factory_preview_delete(bigint,bigint,text,bigint,jsonb) TO app_runtime;
GRANT EXECUTE ON FUNCTION app_schema.factory_execute_delete(bigint,bigint,text,bigint,bigint,jsonb,text,uuid) TO app_runtime;
GRANT EXECUTE ON FUNCTION app_schema.factory_archive_packing_product(bigint,bigint,jsonb,bigint,boolean,text) TO app_runtime;
GRANT EXECUTE ON FUNCTION app_schema.factory_audit_costing_delete(bigint,bigint,bigint,bigint) TO app_runtime;
-- Existing V53 endpoint:
GRANT EXECUTE ON FUNCTION app_schema.factory_delete_packing_product(bigint,bigint,bigint,bigint,bigint,bigint,bigint,jsonb,text) TO app_runtime;
-- Read access required by existing Packing workflows and the archive list:
GRANT SELECT ON app_schema.factory_packing_stock,app_schema.factory_packing_stock_all,app_schema.factory_packing_product_archives TO app_runtime;
```

No deployed migration was changed: V54 introduces management and V55 adds
Packing archives. Existing Factory tests use a V35 baseline with legacy
Hibernate tables, then run all actual Factory migrations. An empty database's
legacy V26 path still depends on `pos_receipts` being provisioned by Hibernate.
No production database or deployment is used for testing.

## Verification and changed files

Final verification used disposable PostgreSQL **16.14**, an explicit
`costing_test` database and isolated schemas. No production connection was used.

```powershell
$env:COSTING_TEST_URL='jdbc:postgresql://localhost:55439/costing_test'
$env:COSTING_TEST_PASSWORD='<disposable test password>'
.\mvnw.cmd test
```

Result: **BUILD SUCCESS ? 439 tests, 0 failures, 0 errors, 49 skipped**.
The skipped tests require separate opt-in environments. All enabled Factory
PostgreSQL tests ran, including **33 unified deletion integration scenarios**,
3 new API/authorization tests and the existing Packing/Production/Receiving/
Costing/dispatch regression tests. Full output is retained locally in
`target/factory-deletion-verification.log`.

Coverage includes exact retry and competing UUIDs, stale Warehouse child changes,
confirmed receipt reversal, shared Production stock, retained financial batches,
original order/import references, dispatch/POS protection, archive/restore and
existing-order confirmation, tenant isolation, non-owner database privileges,
ordinary immutable triggers, failure during deletion and deferred commit rollback.
Existing upgrade tests now include V54/V55 and compare only unchanged business
fields across additive Warehouse/Location version columns. Legacy database
fixtures include persisted actor role/tenant columns; the standalone Costing
HTTP test registers the actual Costing exception advice.

Implementation files:

- `factory/deletion/FactoryDeletionController.java`, `FactoryDeletionService.java`,
  `FactoryDeletionExceptionHandler.java`: unified API, authorization and errors.
- `factory/costing/CostingRepository.java`, `CostingService.java`: audited legacy
  deletion/item removal and retained history references.
- `factory/packing/PackingService.java`: active versus existing-order resolution.
- `factory/receiving/ReceivingService.java`: Warehouse/Location list versions.
- `db/migration/V54__factory_delete_management.sql` and
  `V55__factory_packing_product_archives.sql`: additive database implementation.
- `FactoryDeletionApiTest.java`, `FactoryDeletionPostgresTest.java`: new tests.
- Existing `CostingPostgresTest`, `FactoryCheckoutMigrationPostgresTest`,
  `RawReceivingBatchMigrationPostgresTest`, `ReceivingMigrationPostgresTest`,
  `ReceivingPostgresTest`: migration/fixture and compatibility verification.
- This document and `factory-packing.md`: API and dependency documentation.

For Packing eligibility, `archiveVersion` and `archived` are returned alongside
the preview. These describe the visibility transition version, including a
previously restored product. A blocked Packing preview still returns its
complete current `identity`/Production versions, enabling the Archive alternative
without permitting unsafe hard deletion. Use `archiveVersion` as `version` for
archive/restore; use the conventional outer 0 plus Production versions for
aggregate hard deletion.
