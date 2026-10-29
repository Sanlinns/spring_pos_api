# Factory Packing API

Full standalone create/get/update/confirm/cancel/reprice request and response fixtures are in [factory-packing-examples.json](factory-packing-examples.json). The reprice fixture is an alternative DRAFT branch before confirmation.

All routes below require the existing authenticated Factory owner USER/ROLE_ADMIN session. The server derives the tenant from AccountPrincipal. No request accepts a shop identity as authority. JSON requests use `Content-Type: application/json`; successful operations return HTTP 200. UUID order/customer IDs are server generated. Pagination is zero based, size 1–100 (default 50), with `content`, `page`, `size`, `totalElements`.

Packing sells existing confirmed Production packages. DRAFT saves never reserve stock. CONFIRMED orders reserve packages; CANCELLED orders release them once. Physical stock, Production output, Receiving records and POS receipts are unchanged by order operations. [Dispatch](factory-dispatch.md) consumes existing reservations and physical stock, and exposes separate fulfillment progress without changing confirmed order documents. Whole-order cancellation after any confirmed Dispatch returns ORDER_ALREADY_DISPATCHED. Unshipped DRAFT/CONFIRMED orders can still be cancelled; CANCELLED is terminal. SHOP_TRANSFER, CONSIGNMENT and returns remain unsupported.

## Customers

`POST /api/factory/customers`

```json
{"type":"SHOP","code":" shop-001 ","name":"Downtown shop","phone":"091234567","address":"Yangon","active":true}
```

Response:

```json
{"id":"a8c3dd9d-38ad-4fb8-a001-c30d6ba8ebbd","type":"SHOP","code":"SHOP-001","name":"Downtown shop","phone":"091234567","address":"Yangon","active":true,"version":0}
```

`type` is SHOP or CUSTOMER; a SHOP needs no POS account. Omit code (or send blank) to generate `CU-` plus 32 uppercase UUID hex characters. Codes normalize to uppercase, have 1–100 ASCII characters matching `[A-Z0-9][A-Z0-9._:-]{0,99}`, and cannot start with `FC-`. They are Code128 compatible and unique within the owning tenant. Name is required, max 200; phone max 50; address max 2000. The database enforces tenant/code uniqueness. A duplicate returns 409 `CONSTRAINT_CONFLICT`.

`GET /api/factory/customers?search=shop-001&active=true&page=0&size=20`

```json
{"content":[{"id":"a8c3dd9d-38ad-4fb8-a001-c30d6ba8ebbd","type":"SHOP","code":"SHOP-001","name":"Downtown shop","phone":"091234567","address":"Yangon","active":true,"version":0}],"page":0,"size":20,"totalElements":1}
```

Search matches name/code case insensitively and phone by substring. Omit active for both states. `GET /api/factory/customers/a8c3dd9d-38ad-4fb8-a001-c30d6ba8ebbd` returns the same customer object. A foreign-tenant or unknown ID returns 404.

`PUT /api/factory/customers/a8c3dd9d-38ad-4fb8-a001-c30d6ba8ebbd` is a full replacement with optimistic version:

```json
{"type":"SHOP","code":"SHOP-001","name":"Downtown shop","phone":"091234567","address":"Yangon","active":false,"version":0}
```

It returns the customer with `active:false, version:1`. Always send the existing code to retain it. Deactivation preserves order references and historical snapshots. No customer deletion API is exposed. Inactive customers cannot receive new/confirmed orders.

## Products and scanning

`GET /api/factory/packing/products?search=Rice&warehouseId=4&locationId=9&batch=FG-A&page=0&size=50`

Optional filters: search (product name or barcode), exact `barcode=FC-12-31`, warehouseId, locationId and normalized batch. Response example:

```json
{"content":[{"costingSheetId":12,"costingItemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A","stockReference":"31:2:4:9:FG-A","productions":[{"id":101,"number":"FP-000000000101"},{"id":102,"number":"FP-000000000102"}],"productionIds":[101,102],"productName":"Rice","barcode":"FC-12-31","packageSize":500,"packageSizeUnit":"g","saleUnit":"pack","packagedPhotoUrl":null,"currency":"MMK","unitPrice":"8500","pricingVersion":3,"onHandQuantity":"34","reservedQuantity":"10","availableQuantity":"24","orderable":true}],"page":0,"size":50,"totalElements":1}
```

One row represents the established finished balance key (tenant, item, immutable Production source version, warehouse, location, upper/trimmed batch). Multiple confirmed Productions are references to that one balance, never multipliers. Draft/cancelled Productions and receiving-only stock are excluded. If a balance has both Receiving and Production origins, its shared physical quantity remains authoritative. `availableQuantity = onHandQuantity - reservedQuantity`.

`unitPrice` is the current finalized Costing item's calculation `values.price` (list selling price), not the old Production snapshot or discounted price. The current Costing sheet version is `pricingVersion`; it can differ from `sourceVersion`. A missing/incomplete current price or inactive location yields `orderable:false`; missing price is null. Do not enable adding such a product to a new order. Current finalized Costing business fields are immutable under existing rules; copying a Costing creates different item IDs, not a replacement price for old stock. No cross-sheet price substitution is inferred. Package metadata and image URL come from the immutable Production snapshot.

`GET /api/factory/packing/lookup?barcode=%20shop-001%20`

```json
{"barcode":"SHOP-001","results":[{"type":"CUSTOMER","customer":{"id":"a8c3dd9d-38ad-4fb8-a001-c30d6ba8ebbd","type":"SHOP","code":"SHOP-001","name":"Downtown shop","phone":"091234567","address":"Yangon","active":true,"version":0}}]}
```

`GET /api/factory/packing/lookup?barcode=FC-12-31`

```json
{"barcode":"FC-12-31","results":[{"type":"PRODUCT","products":{"content":[{"costingSheetId":12,"costingItemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A","stockReference":"31:2:4:9:FG-A","productions":[{"id":101,"number":"FP-000000000101"},{"id":102,"number":"FP-000000000102"}],"productionIds":[101,102],"productName":"Rice","barcode":"FC-12-31","packageSize":500,"packageSizeUnit":"g","saleUnit":"pack","packagedPhotoUrl":null,"currency":"MMK","unitPrice":"8500","pricingVersion":3,"onHandQuantity":"34","reservedQuantity":"10","availableQuantity":"24","orderable":true}],"page":0,"size":100,"totalElements":1}}]}
```

Product content can contain multiple batches/locations/source versions. Show those choices in the scan confirmation dialog. Lookup returns the first 100 matching stock keys; if totalElements exceeds 100, fetch further pages using products with the exact barcode. Unknown/inactive customer codes return `{"barcode":"UNKNOWN","results":[]}`. All lookup data is tenant scoped.

## Orders

`POST /api/factory/orders`, header `Idempotency-Key: packing-create-001`:

```json
{"buyerId":"a8c3dd9d-38ad-4fb8-a001-c30d6ba8ebbd","deliveryDate":"2026-11-01","phone":"091234567","address":"Yangon","note":"Morning delivery","clientDraftId":"c08aed45-a2d2-4414-b9bb-b1d5855b28b6","lines":[{"costingSheetId":12,"costingItemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A","productionIds":[101,102],"quantity":"2","unitPrice":"8500","pricingVersion":3,"currency":"MMK"}]}
```

Response (also the shape returned by `GET /api/factory/orders/7c678e7b-e473-470e-9f27-98227a135a50`):

```json
{"id":"7c678e7b-e473-470e-9f27-98227a135a50","orderNumber":"FO-000000000001","status":"DRAFT","version":0,"clientDraftId":"c08aed45-a2d2-4414-b9bb-b1d5855b28b6","buyerId":"a8c3dd9d-38ad-4fb8-a001-c30d6ba8ebbd","customer":{"id":"a8c3dd9d-38ad-4fb8-a001-c30d6ba8ebbd","type":"SHOP","code":"SHOP-001","name":"Downtown shop","phone":"091234567","address":"Yangon","active":true,"version":0},"deliveryDate":"2026-11-01","phone":"091234567","address":"Yangon","note":"Morning delivery","currency":"MMK","total":"17000","lines":[{"costingSheetId":12,"costingItemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A","stockReference":"31:2:4:9:FG-A","productions":[{"id":101,"number":"FP-000000000101"},{"id":102,"number":"FP-000000000102"}],"productionIds":[101,102],"productName":"Rice","barcode":"FC-12-31","packageSize":500,"packageSizeUnit":"g","saleUnit":"pack","packagedPhotoUrl":null,"currency":"MMK","unitPrice":"8500","pricingVersion":3,"quantity":"2","lineTotal":"17000"}]}
```

`GET /api/factory/orders?status=DRAFT&page=0&size=50` returns the standard page envelope with order objects. Status filter is optional.

`PUT /api/factory/orders/7c678e7b-e473-470e-9f27-98227a135a50` replaces a DRAFT header/cart:

```json
{"buyerId":"a8c3dd9d-38ad-4fb8-a001-c30d6ba8ebbd","deliveryDate":"2026-11-01","phone":"091234567","address":"Yangon","note":"Morning delivery","version":0,"lines":[{"costingSheetId":12,"costingItemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A","quantity":"3","unitPrice":"8500","pricingVersion":3,"currency":"MMK"}]}
```

Returns the full order with version 1, quantity `"3"`, lineTotal/total `"25500"`. Existing lines retain accepted prices and snapshots regardless of resubmitted price/name/productionIds. Removing and adding a stock key in a later save makes it a new line requiring a current quote. Duplicate stock keys in a single cart are rejected (400); merge them in the Drawer. Require 1–100 lines, each a positive whole package count below 1e24. Supported currencies: MMK, JPY; mixed currencies are rejected. All price, amount and quantity arithmetic uses BigDecimal; money and package counts are JSON strings. No currency conversion or MMK relabeling occurs. Delivery date is required (1900–9999); phone/address/note max lengths are 50/2000/2000. Stock availability is revalidated at confirmation, so saving more than currently available is permitted.

Names, productionIds, snapshots, totals, availability and submitted stockReference are never authorities. Send costingSheetId, costingItemId, sourceVersion, warehouseId, locationId and batch to identify stock. **The frontend must additionally retain/send `pricingVersion`** from the products API when creating/adding/repricing a line.

## Confirm, cancel and explicit reprice

`POST /api/factory/orders/7c678e7b-e473-470e-9f27-98227a135a50/confirm`, header `Idempotency-Key: packing-confirm-001`:

```json
{"version":1}
```

Returns the full order with status CONFIRMED and version 2; every line is reserved atomically. A failure leaves the entire order DRAFT and creates no reservations, revisions or idempotency result. Prices and snapshots are immutable after confirmation.

`POST /api/factory/orders/7c678e7b-e473-470e-9f27-98227a135a50/cancel`, header `Idempotency-Key: packing-cancel-001`:

```json
{"version":2}
```

Returns the full order with status CANCELLED and version 3. Reservations release once; physical stock is unchanged. A new cancellation key against a CANCELLED order returns INVALID_STATUS; replay the original key to retrieve the original success.

If pricingVersion changed, show the current price/version to the operator before repricing. `POST /api/factory/orders/7c678e7b-e473-470e-9f27-98227a135a50/reprice`, header `Idempotency-Key: packing-reprice-001` (example against a DRAFT at version 1):

```json
{"version":1,"lines":[{"costingItemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A","pricingVersion":4,"unitPrice":"8500","currency":"MMK"}]}
```

Supply every existing line, in existing order, with unchanged stock identity and the latest explicit price quote. Reprice validates each quote, changes only accepted pricingVersion/unitPrice/lineTotal/total, increments the order version to 2, and returns the full order. It does not reserve stock or silently alter package/customer snapshots. Confirm using version 2 afterwards. Reprice is DRAFT only and itself durable/idempotent. A stale reprice quote is PRICE_CHANGED.

## Errors and retry rules

Structured conflict responses use HTTP 409. Exact examples:

```json
{"code":"STOCK_SHORTAGE","details":{"stockReference":"31:2:4:9:FG-A","requestedQuantity":"30","availableQuantity":"24"}}
```

```json
{"code":"STALE_VERSION","details":{"currentVersion":2}}
```

```json
{"code":"PRICE_CHANGED","details":{"current":{"costingSheetId":12,"costingItemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A","stockReference":"31:2:4:9:FG-A","productions":[{"id":101,"number":"FP-000000000101"},{"id":102,"number":"FP-000000000102"}],"productionIds":[101,102],"productName":"Rice","barcode":"FC-12-31","packageSize":500,"packageSizeUnit":"g","saleUnit":"pack","packagedPhotoUrl":null,"currency":"MMK","unitPrice":"8500","pricingVersion":4,"onHandQuantity":"34","reservedQuantity":"10","availableQuantity":"24","orderable":true}}}
```

Other conflicts: PRICE_UNAVAILABLE (details is the current product), STOCK_UNAVAILABLE, INVALID_STATUS, CLIENT_DRAFT_CONFLICT and CONSTRAINT_CONFLICT. Invalid fields/quantities/currency/duplicate lines return 400 INVALID_REQUEST. An unknown/foreign customer or order returns 404; untrusted/missing sessions and unauthorized accounts return 401/403.

Create, confirm, cancel and reprice **require** `Idempotency-Key`: 8–128 ASCII letters/digits or `. _ : -`. Keys persist in PostgreSQL per tenant and operation (transitions also include order ID). Same key + structurally equal JSON returns the original response even after the order changes. Different JSON returns:

```json
{"code":"IDEMPOTENCY_CONFLICT","details":{"operation":"CREATE"}}
```

Object property order is immaterial; array order, JSON value types and explicit null versus omitted fields matter. Reuse the original exact request on network retries. Failed operations roll back their idempotency entry; after resolving a failure a fresh payload/key is recommended. PUT uses optimistic version rather than an idempotency key; on a lost response, GET before retrying.

`clientDraftId` is an additional tenant-scoped unique import UUID. A different create key with the same clientDraftId and identical import payload returns the existing order; a changed payload returns CLIENT_DRAFT_CONFLICT with orderId. It never imports a second order. Edit the existing order through PUT, not another create.

## Browser draft/customer migration

1. Keep a local-to-server customer UUID map. Search/lookup the customer's code in this authenticated tenant. Ask the operator to choose an existing destination or POST a new customer. Never treat a browser-local UUID as a verified server buyerId. Customer creation is not idempotent: retain a chosen code so a lost response can be resolved by exact code lookup (or search including inactive records) before retrying.
2. Replace the draft buyerId with the returned server UUID. Refresh its stock keys from products or barcode lookup; retain immutable sourceVersion and the independent pricingVersion/current unitPrice/currency. Let the operator accept any changed quote or missing stock/customer mapping.
3. Generate/persist one clientDraftId UUID per browser draft and one create Idempotency-Key. Store the exact serialized import payload for retries. After success persist the server order ID/version and route subsequent edits to PUT.
4. Add one package on a card click, merge duplicate stock keys client side, and send the cart on save. Confirm only through the confirm endpoint. Refresh products on existing stock SSE `stock-change`/`refresh` events; reservation-only balance updates now advance those same durable revisions. POS mapping `stock_quantity`/`available_pos_quantity` also exclude reservations. Existing stock balance responses expose `reserved_quantity` and `available_quantity`; `remaining_quantity` remains physical stock.

## Verification

`ProductionPostgresTest` covers the Production-to-Packing lifecycle using real Flyway migrations, balance row locks, competing confirmations, rollback, reservations, POS mapping/conversion/sales, and stock revisions. Run with `COSTING_TEST_URL=jdbc:postgresql://localhost:<port>/costing_test` and `COSTING_TEST_PASSWORD`, using a disposable PostgreSQL database. Integration tests create/drop only random test schemas. Migration upgrade tests retain checksums and snapshot old stock history while allowing the new reserved_quantity column (default zero). No Flyway repair/reset is required.

Verified against HEAD `215c4b9ef210a3298e01af03acd00a08113fb27a` on main, using a disposable PostgreSQL 17.11 container:

- `mvnw.cmd -DskipTests compile`: passed.
- `mvnw.cmd -Dtest=!PosApplicationTests test` with COSTING_TEST_URL/COSTING_TEST_PASSWORD: passed. All Factory integration tests ran, including upgrade migrations and Receiving/Production/checkout regressions.
- Final changed-test run: `mvnw.cmd -Dtest=ProductionPostgresTest,FactoryCheckoutSpringPostgresTest,PackingControllerTest test`: 39 passed, zero failures/errors/skips.
- Current combined reports: 279 passed, 47 skipped; all 159 Factory tests passed. Skips are unrelated opt-in SessionIntegrationTest (26), CalendarEntryPostgresTest (5), TimezoneMigrationTest (1), StockIntegrationTest (12), StockMigrationTest (3), whose separate database environment variables were not configured.
- `git diff --check`: passed.

The unrestricted suite was attempted. PosApplicationTests cannot bootstrap an empty database because the pre-existing V26 migration references missing `pos_receipts`. Its initial unconfigured attempt also lacked JWT_SECRET. This smoke test was excluded from the successful broader run; no existing migration was changed or repaired. The temporary test-only JWT configuration used during diagnosis was not committed.

Changed files:

- New `factory/packing/PackingService.java`, `PackingController.java`, `PackingExceptionHandler.java`; new HTTP contract tests `factory/packing/PackingControllerTest.java`.
- New `V47__factory_packing_orders.sql`: customers, orders, durable retry records, reservation history, finished balance reserved quantity, order/reservation guards, Packing read view. V1–V46 remain unchanged.
- `factory/stock/FactoryStockService.java`, `FactoryStockController.java`, `factory/receiving/ReceivingService.java`: reservation-aware stock consumption/availability responses.
- `factory/costing/CostingSheet.java`: align status length with the existing varchar(30) database column, so Hibernate update does not attempt to widen a view-dependent column.
- `factory/costing/ProductionPostgresTest.java`, `FactoryCheckoutSpringPostgresTest.java`: Packing lifecycle, precision, tenant isolation, reservations, locking and real POS receipt coverage.
- `factory/costing/CostingPostgresTest.java`, `FactoryCheckoutMigrationPostgresTest.java`, `RawReceivingBatchMigrationPostgresTest.java`, `ReceivingMigrationPostgresTest.java`: advance latest migration assertions and preserve old stock snapshot assertions across the new default-zero reserved quantity column.
- `docs/factory-packing.md`, `docs/factory-packing-examples.json`: contracts, import/retry rules, examples and verification record.

Limitations: owner-only access initially; no customer create idempotency endpoint; barcode lookup pages at 100 stock keys; no replacement pricing across copied Costing items; no transfers, consignment, returns or cancel-remaining operation. Dispatch fulfillment is documented separately. An order reserves from the shared established stock key; it does not allocate particular Production IDs within that key.

## Permanent Packing Product deletion

`DELETE /api/factory/packing/products` requires an authenticated Factory owner
with both the persisted ADMIN role and ROLE_ADMIN authority. Tenant and deleting
user IDs come only from the validated principal. This does not delete an order.

```json
{
  "costingSheetId": 12,
  "costingItemId": 31,
  "sourceVersion": 2,
  "warehouseId": 4,
  "locationId": 9,
  "batch": "FG-A",
  "productions": [{"id": 101, "version": 1}, {"id": 102, "version": 1}],
  "reason": "Unused production entered in error"
}
```

All identity fields and the complete, distinct list of confirmed Production IDs
and versions are required. Product listing and barcode lookup now include
`productions[].version`. `sourceVersion` identifies the original Costing revision;
it is not an optimistic version. Reload the product before deletion. Batch is
trimmed and uppercased. Reason is optional, at most 1000 characters. Up to 1000
Productions may be submitted; larger aggregates must be reviewed separately.

HTTP 200 is returned only after the surrounding Spring transaction commits:

```json
{"deleted":true,"costingItemId":31,"sourceVersion":2,"warehouseId":4,"locationId":9,"batch":"FG-A"}
```

Deletion removes all contributing confirmed Productions, their output and
consumption rows, and the exact finished balance. `factory_packing_stock` is a
view and is never deleted directly. The deleted identity disappears from both
Packing Products and barcode lookup. Other stock identities with the same
barcode remain discoverable. There is no tombstone hiding the original stock.
A repeated delete returns 404; two simultaneous deletes cannot both succeed.

Eligibility is validated inside PostgreSQL after locking. Refusal cases include:

- Any order document referencing the exact stock identity, including DRAFT,
  CANCELLED and soft-deleted orders, and any reservation (even released).
- Dispatch movements or POS sales; even an unused immutable POS mapping blocks
  deletion. Order, dispatch, payment and sale history is never removed.
- A Finished Receiving sharing the stock key, warehouse archive metadata, or
  draft/cancelled Productions sharing the output identity.
- Nonzero recorded Production waste, which cannot safely be returned to usable Bulk stock.
- Missing/mismatched consumption or output ledgers, insufficient/extra finished
  stock, nonzero reservations, or a Bulk balance that does not reconcile with
  receipt movements minus all historical Production consumptions.
- Changed/missing Production IDs or versions, or any remaining foreign key
  dependency. Costing, Receiving and their financial/raw-material histories stay.

Production consumes **Bulk base quantity**, not `factory_raw_balances` lots.
Reversal restores each eligible Production's recorded consumption (only runs
with zero recorded waste), grouped by original Bulk batch; it never infers consumption
from current finished stock. This is an administrative reversal of an erroneous
unused run, not a physical disassembly or a return workflow. Do not use it for
actual lost/destroyed stock. Other Productions' Bulk consumption and output are
preserved, including later runs; no raw receiving lot is credited. There is no
Production-output-to-Production-input dependency in the current schema. Future
inventory operations introducing such dependencies must extend this validator
before becoming eligible for this deletion mechanism.

Lock order is the existing shop advisory transaction lock, Production rows by
ID, Bulk keys in batch order, then the finished balance. The shop lock is shared
with checkout, receiving, production, order confirmation, dispatch and warehouse
archiving. Row locks and foreign keys provide additional protection. The
Production-set comparison detects stale views, including newly added runs.
Any failure rolls back inventory, deletions, stock events and audit together.
Deadlock/serialization conflicts return 409; reload before retrying.

Errors have a `code` plus `details.message` for domain conflicts:

| HTTP | Code / meaning |
| --- | --- |
| 400 | INVALID_REQUEST: incomplete identity or invalid versions/text |
| 401 | Unauthenticated session |
| 403 | Factory owner/ADMIN authorization required |
| 404 | Unknown or other-tenant Packing Product |
| 409 | PACKING_PRODUCT_REFERENCED: order or reservation history |
| 409 | PACKING_PRODUCT_DISPATCHED: dispatch history |
| 409 | PACKING_PRODUCT_SOLD: POS sale history |
| 409 | PACKING_PRODUCT_STOCK_CONFLICT: ledger mismatch or concurrent change |
| 409 | PACKING_PRODUCT_IMMUTABLE_DEPENDENCY: mapping, receiving, archive or other retained reference |
| 409 | STALE_VERSION: reload complete Production set and versions |
| 500 | INTERNAL_ERROR: unexpected database failure; no successful deletion |

V53 adds the immutable `factory_packing_product_deletions` audit with tenant and
full product identity, full Production snapshots/IDs, name, barcode, previous
stock, each Bulk reversal, actor, timestamp and optional reason. Audit UPDATE,
DELETE and TRUNCATE are rejected. Authentication secrets are not recorded.
Stock events and revision counters are updated transactionally for polling.
Existing Production idempotency responses remain historical evidence; they do
not recreate deleted Productions or make them selectable.

### Database privileges

Use a trusted migration owner and a separate runtime role without SUPERUSER,
BYPASSRLS, ownership, schema CREATE or membership in the migration role. Runtime
must not receive writes to `factory_packing_delete_scope` or the deletion audit,
nor blanket grants on all new tables. The migration revokes PUBLIC access to
these tables and EXECUTE on the deletion operation/private scope helper. Grant
only this operation explicitly to the trusted backend runtime role (replace
`app_schema` and `app_runtime` with deployment values):

```sql
GRANT EXECUTE ON FUNCTION app_schema.factory_delete_packing_product(
 bigint,bigint,bigint,bigint,bigint,bigint,bigint,jsonb,text
) TO app_runtime;
```

The shared backend database role is trusted to pass the authenticated actor and
tenant; it is not an end-user database interface. The function additionally
checks persisted actor shop/ADMIN and Factory business type. SECURITY DEFINER
functions pin the migration schema, pg_catalog and pg_temp (last); caller search
paths/temp tables cannot replace trusted relations. The private scope records
only the validated tenant/Production IDs for the current backend and transaction
and is removed before return. No caller-set session flag, generic bypass,
trigger disabling, replication-role change or cascading history deletion exists.
As with existing immutable guards, database owners/superusers can change DDL;
these administrative credentials must not be exposed to ordinary queries.

Integration tests require an explicitly disposable database named `costing_test`:

```powershell
$env:COSTING_TEST_URL='jdbc:postgresql://localhost:55439/costing_test'
$env:COSTING_TEST_PASSWORD='<test password>'
.\mvnw.cmd '-Dtest=PackingProductDeletePostgresTest,PackingProductDeleteApiTest' test
```

The PostgreSQL tests execute real V36-V53 Factory migrations after a V35 baseline
and provision minimal legacy Hibernate tables, matching existing Factory tests.
The legacy all-migrations-from-empty path fails at V26 because `pos_receipts`
was created by Hibernate rather than an earlier Flyway migration.

### Implementation verification

- PostgreSQL 16.14 targeted run: 39 tests passed, 0 failures/errors/skips,
  including 22 permanent-product-deletion database tests and existing Packing
  Order deletion/permission/controller tests.
- Command: `.\mvnw.cmd '-Dtest=PackingProductDeletePostgresTest,PackingProductDeleteApiTest,PackingControllerTest,PackingDeletePostgresTest,PackingDeletePermissionTest' test`.
- Full run with COSTING_TEST_URL enabled: 397 tests, 6 failures, 0 errors,
  49 skipped. Five older assertions assume fixed migration versions/counts:
  CostingPostgresTest.flywayMigrationNumericColumnsSnapshotsCurrencyAndVersions;
  FactoryCheckoutMigrationPostgresTest.v43UpgradePreservesExistingReceiptMappingSaleAndBalanceAndSeedsSharedRevision;
  RawReceivingBatchMigrationPostgresTest.upgradeFromV41PreservesRawInventoryAndLegacyQuantityConstraints;
  ReceivingMigrationPostgresTest.freshReceivingSchemaAppliesOriginalV38ThenV39AndValidates;
  ReceivingMigrationPostgresTest.upgradeFromOriginalAppliedV38PreservesAllReceivingAndStockData.
  ReceivingPostgresTest.apiValidationErrorsAndDeletionConflictAreStructured
  also expects 409 but receives 400 in the unchanged Receiving API.
- Logs: target/packing-product-final-test.log and
  target/packing-product-full-test.log. Tests used a disposable PostgreSQL
  container and isolated schemas; no production database was accessed.
