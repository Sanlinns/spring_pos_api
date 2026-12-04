# POS custom selling prices

Current permission behavior: [owner and cashier permission fix](pos-price-override-permission-fix.md) supersedes the earlier opt-in requirement. Owners and explicitly granted accounts no longer require a separate enabled=true setting; explicit enabled=false remains a kill switch.

Current contract: see [Mini Shop editable prices](pos-editable-selling-prices.md) for custom line totals, separate prices on repeated products, owner-managed permissions, V67 and structured error codes.

## Cause and implementation

POST /api/pos/receipts previously required items[].price to equal Product.productPrice. The frontend's approved 7500 price therefore conflicted with an 8000 catalog price. The receipt service now uses an explicitly supplied, validated price for this transaction when POS_PRICE_OVERRIDE is authorized. If omitted/null, price still defaults to the catalog for legacy clients; there is no separate override-intent field requiring a price. Equal catalog prices need no override grant. Zero custom prices, negatives, values above NUMERIC(15,2), unsupported nonzero decimal places and values above the configured override ceiling are rejected. Existing zero-priced catalog products retain their normal behavior.

The catalog price is never assigned from the request or changed by checkout. Receipt item price continues to mean the actual unit price. originalUnitPrice snapshots the locked catalog price. New receipt history fields expose priceOverridden, priceOverrideUserId or priceOverrideStaffId, and priceOverriddenAt. Existing receipt queries use stored item prices/line totals and stored receipt totals; there is no live POS sales-report query substituting Product.productPrice. A PostgreSQL regression verifies catalog changes do not change historical revenue.

BigDecimal and HALF_UP to two decimals are preserved. Item catalog discounts apply to the approved selling price. Subtotal sums rounded item totals. Existing receipt discount authorization and per-shop tax/exemption configuration remain unchanged. Grand total, explicit tender and change are checked against server calculations. Monetary totals may be omitted by older clients and are calculated; supplied totals must match. CASH tender may remain omitted for existing clients that do not track it; explicit tender must cover the total. Non-CASH tender remains zero/absent. No tax rule was disabled.

## Permission configuration

The existing authorization model has account type USER with owner role ADMIN, and separate STAFF accounts. AccountContextService deliberately resolves all staff as STAFF regardless of stored or submitted role labels. No general-purpose permission assignment mechanism existed. POS_PRICE_OVERRIDE is implemented as a server-configured shop-scoped permission, disabled by default.

Configure only the intended shop, replacing 10 with its real database shop ID:

```properties
pos.receipts.shops.10.price-override.enabled=true
pos.receipts.shops.10.price-override.max-unit-price=1000000.00
# Optional: internal staff primary keys, not display staffId values.
pos.receipts.shops.10.price-override.staff-ids=17,23
```

When enabled, authenticated USER/ADMIN owners can override prices. Only STAFF accounts explicitly listed for that authenticated shop can do so. Staff are never all granted access. Empty staff-ids grants none. The default maximum is the NUMERIC(15,2) ceiling, 9999999999999.99; configure a lower business ceiling before enabling if needed. No permission-management UI or API was introduced. Remove a staff ID or disable the shop setting to revoke new overrides.

Policy evaluation resolves the current JWT-derived persistent account through AccountContextService, checks product/shop ownership and the current shop business type, and does not read authorization from the request. Overrides are limited to SUPERMARKET, FASHION, FRUIT and BOTH shops using the ordinary receipt endpoint. RESTAURANT and FACTORY shops and Factory-mapped inventory cannot use them. No Binhlaig shop ID or credentials are hardcoded. Existing authenticated feature/plan checks remain in place.

Completed request retries return their saved result even if permissions, catalog price, availability or remaining stock have changed; this is replay of a completed payment, not new authorization to sell again. JWT/session validation and controller feature gates still run.

## Inventory and idempotency

Quantity remains in the original stock unit. A Viss qty of 0.25 is deducted exactly once, without dividing by 100. The 0.05 minimum, two-place quantity validation, count-unit whole-number rules and existing Factory warehouse conversion rules remain intact. Advisory locks, ordered pessimistic product locking and the existing StockService/StockRequestService transaction are preserved. Duplicate product IDs at the same effective selling price remain separate valid lines; different effective prices are rejected and the transaction rolls back.

POS request fingerprints now canonicalize numeric values and object field order while preserving array order and all string/null fields. For new records, 7500 and 7500.00 (and equivalent qty/total scales) replay identically. Changed prices, quantities or other payload values conflict with HTTP 409. The legacy raw fingerprint is also accepted, so existing exact-payload retries remain supported without rewriting historical records. Historical records did not retain request JSON, so an old raw fingerprint cannot be retroactively normalized; preserve the original payload spelling for payments completed before this change. Non-POS channels, including restaurant payment requests, keep their original fingerprint behavior. Factory sales through the POS endpoint receive the same numeric normalization as other POS sales.

## Migration V66

V66__pos_receipt_price_override_audit.sql adds only nullable columns to pos_receipt_items:

- original_unit_price NUMERIC(15,2)
- price_overridden BOOLEAN
- price_override_user_id BIGINT
- price_override_staff_id BIGINT
- price_overridden_at TIMESTAMPTZ

A check constraint requires new audited overrides to have a different positive actual price, an original price, timestamp and exactly one typed actor ID. New non-overridden snapshots have matching prices and no override actor/time. Legacy rows remain unchanged with null audit fields: their old catalog price and override status are unknown, not invented. No historical price/total is recomputed. Actor IDs are retained as audit snapshots rather than cascading foreign keys to deletable accounts. No existing column is renamed or removed; prior migrations are unchanged. V65 from the earlier decimal-quantity implementation remains required before V66. IF EXISTS supports partial module schemas without receipts. Apply with the normal Flyway deployment, never by running these tests against production.

## API example

For catalog product 1 priced at 8000 per Viss, an authorized actor can send:

```json
{
  "requestId":"550e8400-e29b-41d4-a716-446655440000",
  "paymentMethod":"CASH",
  "subtotal":1875,
  "taxAmount":0,
  "discountPercent":0,
  "grandTotal":1875,
  "cashGiven":2000,
  "changeAmount":125,
  "items":[{
    "productId":"1",
    "qty":0.25,
    "price":7500,
    "discountPercent":0,
    "taxable":false,
    "lineTotal":1875
  }]
}
```

Taxable=false assumes a zero-rate shop or a server-configured exemption under the existing tax policy. Staff metadata can remain in older payloads but is not authoritative.

The POST response remains compatible (illustrative values; actual receipt numbers retain the existing R- format):

```json
{"id":1001,"receiptNo":"R-...","status":"COMPLETED","grandTotal":1875.00,"createdAt":"2026-12-04T11:00:00Z"}
```

GET /api/pos/receipts/{receiptNo} retains its shape, adding item audit fields:

```json
{"productId":"1","qty":0.25,"price":7500.00,"originalUnitPrice":8000.00,"priceOverridden":true,"priceOverrideUserId":7,"priceOverrideStaffId":null,"priceOverriddenAt":"2026-12-04T11:00:00Z","lineTotal":1875.00}
```

Responses use the existing global exception envelope. Invalid requests/totals/tender and unknown/cross-shop products are 400; unavailable sessions are 401; missing override permissions are 403; insufficient stock, unavailable products, concurrent updates and reused request conflicts are 409. The insufficient regular-stock response was corrected from 400 to 409. Cross-shop errors do not disclose whether another shop owns the requested product.

## Frontend integration

- Keep the current route and items[].price field. Send the actual price per original stock unit, not a line total or price per Kyattha. Do not change Product.productPrice via the product management API during checkout.
- Convert Kyattha to Viss once (25 -> 0.25); keep exact decimal arithmetic and HALF_UP money rounding. Include existing catalog discounts and server tax configuration in previews.
- Match subtotal, grandTotal, cashGiven and changeAmount to the chosen price. In this example: 7500 * 0.25 = 1875; 2000 - 1875 = 125.
- Keep one requestId and the submitted payload for retries. Start a new requestId after changing a cart, quantity or price. Do not merge different prices for the same product into one checkout; reject or reconcile them before sending.
- Enable the editing UI only for accounts granted permission by deployment policy. There is no new capabilities endpoint; supply UI capability through existing trusted application/session configuration or hide editing until configured. The backend remains authoritative and may return 403.
- Show 400/403/409 messages without retrying a changed payment under the same ID. Render stored receipt price/lineTotal for historical receipts. New audit response fields are additive; legacy null audit fields mean unknown.

No frontend files were changed. Restaurant APIs and Factory checkout pricing rules were not changed. Configuration-managed staff grants require deployment configuration updates rather than an owner-facing permission UI. Existing tax configuration still needs to be correct for each shop, as documented in pos-decimal-quantity.md.

## Changed files for this task

- src/main/java/com/binhlaig/pos/receipt/service/PosPriceOverridePolicy.java (new): shop/business/account permission checks and override ceiling.
- src/main/java/com/binhlaig/pos/receipt/service/PosReceiptService.java: approved-price calculation, duplicate-price checks, audit snapshots, history mapping and 409 stock errors.
- src/main/java/com/binhlaig/pos/receipt/entity/PosReceiptItem.java: optional audit columns; existing price reused.
- src/main/java/com/binhlaig/pos/receipt/dto/ReceiptItemResponse.java: additive audit fields.
- src/main/java/com/binhlaig/pos/modules/product/StockRequestService.java: POS numeric normalization with legacy fingerprint compatibility.
- src/main/resources/db/migration/V66__pos_receipt_price_override_audit.sql (new): audit columns/constraint preserving historical data.
- src/test/java/com/binhlaig/pos/receipt/service/DecimalReceiptTest.java: authorized/denied/custom/invalid prices, limits, actor/shop/type checks, rounding, duplicate lines and HTTP contract.
- src/test/java/com/binhlaig/pos/receipt/service/PosReceiptAvailabilityTest.java: new policy dependency in fixture.
- src/test/java/com/binhlaig/pos/modules/product/StockIntegrationTest.java: PostgreSQL custom-price persistence, normalized/legacy replay, changed-price conflict, immutable history, rollback and concurrency.
- src/test/java/com/binhlaig/pos/modules/product/StockMigrationTest.java: historical preservation and audit constraint checks.
- src/test/java/com/binhlaig/pos/factory/costing/FactoryCheckoutSpringPostgresTest.java: policy bean and V66 fixture wiring; existing Factory regression coverage retained.
- docs/pos-decimal-quantity.md: points custom-price readers to this implementation.
- docs/pos-custom-selling-price.md (new): this handoff.

The working tree also retains the prior uncommitted decimal-quantity work. No changes have been committed or pushed.

## Verification

`mvnw.cmd clean test` with STOCK_TEST_URL enabled: BUILD SUCCESS, 587 discovered, 322 executed, 265 conditionally skipped, zero failures/errors. This includes 19 PostgreSQL stock integration tests, five PostgreSQL migration tests and 54 receipt unit/API tests. Separate FactoryCheckoutSpringPostgresTest: 15 passed, zero failures/errors/skips. `git diff --check` passed. Unit/API tests, PostgreSQL stock/migration tests and Factory checkout regression tests run with disposable databases; no production database or application credentials are used.
