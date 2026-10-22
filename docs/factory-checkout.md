# Factory inventory and checkout

## Scope and limitations

No applicable AGENTS.md was present in the repository or its parent directories.
Reviewed Receiving, V38/V39 balances and immutable movement triggers, Product/StockService,
POS receipt checkout, restaurant payment checkout and restaurant open-order/cart validation.

Confirmed Receiving balances are the opening source: no backfill, replacement opening balances,
or edits to historical migrations. Drafts do not contribute stock. V40 is the next migration.
The receiving-only immutable ledger remains intact. Sales use a separate immutable ledger.

Only direct warehouse sales exist in this repository. There are no Factory shop-transfer,
consignment, return or adjustment modules. These flows and their history types are NOT
implemented. No claim of transfer/no-double-deduction integration is made for absent modules.
Do not represent transferred stock by creating another warehouse mapping: implement a real
location/transfer ledger before enabling those flows. A POS product maps to one confirmed
Receiving batch/location; automatic multi-batch allocation and mapping replacement are not
implemented. The immutable mapping deliberately prevents silently relocating an existing product.

## API examples

All endpoints use the existing `Authorization: Bearer <access-token>` header. Shop scope is
always taken from the validated AccountPrincipal, never from a request shop ID. Mapping
creation requires ROLE_ADMIN. Staff can read stock in their authenticated shop.

Create a mapping (same-shop POS product 51, confirmed Receiving 90):

```http
POST /api/factory/stock/mappings/51
Authorization: Bearer <access-token>
Content-Type: application/json

{"receivingId":90,"stockUnitsPerSale":2,"posUnit":"box"}
```

Response:

```json
{"productId":51,"receivingId":90,"stockUnitsPerSale":2,"posUnit":"box"}
```

The stock unit is the Receiving `sale_unit`; 1 POS box consumes 2 stock units.
Conversions must yield whole stock quantities because the existing Factory balance uses
whole quantities. Product names and coincident IDs are never used as mapping keys.
Unmapped products in FACTORY shops cannot checkout. Other shops retain legacy product stock.

```http
GET /api/factory/stock/balances?warehouseId=1&locationId=2&batch=A&search=rice&page=0&size=50
GET /api/factory/stock/history?warehouseId=1&locationId=2&batch=A&search=FC-1-1&page=0&size=50
```

Both return `{"content":[...],"page":0,"size":50,"totalElements":1}`.
Balance rows include the existing snake_case balance key fields, `quantity`, `barcode`,
`product_name`, `normalized_batch` and `sale_unit`. History rows include `receiving_id`,
`quantity_delta` (positive receiving, negative sale), `type` (`STOCK_IN` or `SALE_OUT`),
`created_at`, `movement_id` and source location/product metadata. Filters are parameterized.
Search covers Factory snapshot product/barcode and mapped POS product/barcode. Size is 1–100.

Checkout request bodies and response shapes remain unchanged. Example receipt item:
`{"productId":"51","qty":3,"price":100,"lineTotal":300}` within the existing receipt
request with a stable `requestId`, staff and payment fields. This consumes 6 units from the
mapped Receiving warehouse/location/batch, even if legacy product quantity is zero.
Insufficient Factory stock is HTTP 409. Mapping failures are HTTP 409; invalid quantities
are rejected. Existing requestId payload conflict behavior remains HTTP 409.

## Transactions and concurrency

Both existing checkout services use StockRequestService's persisted requestId response cache.
Retries with the same ID/payload return the first result; different payload reuse conflicts.
Frontend must create one requestId per checkout attempt and retain it on timeout/retry/double click.
A new requestId represents a distinct sale.

Lock order is shop advisory lock (shared with Receiving), request advisory lock, then product
and mapped balance row locks. This intentionally serializes checkout within a shop across
all API instances, including carts with reversed product order or several products mapping
to one batch. Balance row locking and a nonnegative database constraint prevent overselling.
Receipt/payment persistence, sale ledger, balance update and request cache use the same
Spring transaction/datasource. Any failure rolls them all back. Mapped sales bypass the
legacy product movement/quantity deduction; cart entry never deducts stock.

## Frontend SSE integration

Use authenticated fetch streaming, not native EventSource (which cannot set the existing
Authorization header). `GET /api/factory/stock/events`, Accept `text/event-stream`.
Never put access/refresh tokens in URLs. The existing JWT filter validates both the access
token and persistent session at connection time. The stream checks session activity/shop
once per second and closes after about 25 seconds, requiring regular JWT reauthentication.
Refresh expired access tokens with the existing refresh flow, then reconnect with the new
Authorization header. Stop reconnecting on logout or revoked-session responses.

Example frames:

```text
event: refresh
data: {"fullRefresh":true}

id: 123
event: stock-change
data: {"refetch":true}
```

On `refresh` and `stock-change`, invalidate cached stock queries and fetch authoritative
balances for the visible filters. Refresh visible product availability from these balances,
not the legacy POS product quantity field. Do not optimistically subtract cart quantities.
Refetch after checkout success and when returning to the tab. Debounce burst invalidations.
Reconnect with backoff after EOF/network errors. Every connection requests a full refresh;
Last-Event-ID replay is unnecessary and not implemented. No balance deltas are trusted.

V40's balance trigger writes a durable shared PostgreSQL event log in the stock transaction.
Polling uses separate committed reads, so rolled-back/uncommitted changes cannot publish.
Every API instance reads the same log; no in-memory-only broadcast is used. Streams send
only the authenticated shop's invalidations. The log currently has no retention cleanup;
add operational retention if volume warrants it. Proxy buffering must be disabled for SSE.

## Tests

FactoryStockServiceTest covers explicit mapping/conversion, warehouse update, bypassing
legacy deduction, insufficient stock, invalid fractional conversion and missing authentication.
FactoryCheckoutPostgresTest covers row-lock concurrency, conversion, insufficient stock,
duplicate ledger rollback, transaction rollback and cross-shop rejection in disposable schemas.
Existing ReceivingPostgresTest covers draft isolation and confirm idempotency; existing
StockIntegrationTest covers receipt request retries/rollback/concurrency for legacy checkout.
The new Factory database tests exercise the stock service, not a full mapped receipt checkout;
a full end-to-end mapped receipt/restaurant integration test remains a coverage limitation.
Transfer tests cannot execute without the absent transfer module.

Run PostgreSQL tests only against a disposable database using COSTING_TEST_URL and
COSTING_TEST_PASSWORD; they create and drop isolated test schemas. No production migration,
deployment or database reset is performed by this change. See the delivery report for actual
executed/skipped results; environment-gated tests are not proof of database correctness.

## Executed validation

Final command: `./mvnw -q -Dtest='!PosApplicationTests' test` — exit 0;
227 discovered, 149 passed, 78 environment-gated tests skipped, zero failures/errors.
The PostgreSQL Factory/Receiving tests were skipped (no COSTING_TEST_URL configured).
PosApplicationTests was excluded because it requires the application's configured database;
the initial full run failed to connect under the sandbox. Initial compilation/stale-class
failures were corrected with a clean build. `git diff --check` passed.
No deployment, database reset, or application migration was run.

## Changed files

New implementation and migration:

- `src/main/java/com/binhlaig/pos/factory/stock/FactoryStockService.java`
- `src/main/java/com/binhlaig/pos/factory/stock/FactoryStockController.java`
- `src/main/resources/db/migration/V40__factory_checkout.sql`

Checkout integration:

- `src/main/java/com/binhlaig/pos/modules/product/StockRequestService.java`
- `src/main/java/com/binhlaig/pos/modules/product/StockService.java`
- `src/main/java/com/binhlaig/pos/receipt/service/PosReceiptService.java`
- `src/main/java/com/binhlaig/pos/restaurant/payment/RestaurantPaymentService.java`
- `src/main/java/com/binhlaig/pos/restaurant/order/RestaurantOpenOrderService.java`

New tests:

- `src/test/java/com/binhlaig/pos/factory/stock/FactoryStockServiceTest.java`
- `src/test/java/com/binhlaig/pos/factory/stock/FactoryStockControllerTest.java`
- `src/test/java/com/binhlaig/pos/factory/costing/FactoryCheckoutPostgresTest.java`

Existing test updates (constructor dependencies, isolated schema prerequisites and next-version assertions):

- `src/test/java/com/binhlaig/pos/modules/product/StockServiceTest.java`
- `src/test/java/com/binhlaig/pos/modules/product/StockIntegrationTest.java`
- `src/test/java/com/binhlaig/pos/receipt/service/PosReceiptAvailabilityTest.java`
- `src/test/java/com/binhlaig/pos/restaurant/order/RestaurantOpenOrderServiceTest.java`
- `src/test/java/com/binhlaig/pos/restaurant/order/RestaurantItemCancelServiceTest.java`
- `src/test/java/com/binhlaig/pos/auth/session/SessionIntegrationTest.java`
- `src/test/java/com/binhlaig/pos/factory/costing/CostingPostgresTest.java`
- `src/test/java/com/binhlaig/pos/factory/costing/ReceivingPostgresTest.java`
- `src/test/java/com/binhlaig/pos/factory/costing/ReceivingMigrationPostgresTest.java`

Documentation: `docs/factory-checkout.md`.
