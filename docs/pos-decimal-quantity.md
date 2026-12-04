# Decimal POS receipt quantities

Current contract: see [Mini Shop editable prices](pos-editable-selling-prices.md) for custom line totals, separate prices on repeated products, owner-managed permissions, V67 and structured error codes.

Implemented against origin/main f946601 (verified by fetch on 2026-12-04). No commits or pushes were made.

## Original findings

Receipt request/response/entity quantities were Integer; missing quantities silently became 1. StockService, stock movement balances, ProductResponse inventory fields and FactoryStockService already used BigDecimal. Checkout accepted client prices, item discounts, totals and cashier display identities without verification. StockRequestService already provided transactional PostgreSQL advisory locks, ordered product locks, payload fingerprints and response replay.

Repository-wide quantity/reporting inspection found no live POS item quantity aggregation requiring a Java query change. V26's historical SUM(i.qty) is a one-time snapshot into numeric inventory fields; PostgreSQL SUM supports the widened quantity. Existing migrations contain no dependent POS qty views/functions/triggers. Restaurant quantity models remain integer and unchanged. Out-of-repository database objects cannot be inspected here.

## Quantity and inventory contract

POST /api/pos/receipts and JSON field names are unchanged. qty is always the original product stock unit, a positive NUMERIC(12,2) value, maximum 9999999999.99. Unsupported nonzero decimal digits are rejected, never rounded. Trailing zeroes are insignificant.

Viss aliases are NFC-normalized, trimmed and case-insensitive: ပိဿာ, ပိသာ, viss. Minimum receipt qty for these products is 0.05 Viss. The two-decimal stock scale means each increment represents one whole Kyattha; increments need not be multiples of five. Count units piece/pieces, ခု, bottle/bottles, ဘူး, pack/packs, ထုပ် and carton/cartons require whole quantities. Products stocked in Kyattha also require whole quantities and receive no conversion. Other units, including kg/g, receive no Viss minimum or conversion. Existing blank/unknown units retain their previous acceptance of integer quantities and allow supported decimals.

The backend does not divide qty by 100. The frontend converts 25 Kyattha to 0.25 before submitting. Example: stock 25.50, price 8000 per Viss, qty 0.25 -> line/grand total 2000.00, remaining stock 25.25, sold increment 0.25, movement delta -0.25.

All stock work still goes through StockService.sell. Factory mappings still use FactoryStockService and require a positive whole warehouse quantity after mapping. No second deduction exists. Existing advisory locks, ordered row locks, shop ownership checks, availability checks and receipt transaction boundaries remain intact. Repeated product lines accumulate safely in the same transaction. A failure rolls back receipts, stock, movements and request records together.

## Migration

V65__pos_receipt_decimal_quantity.sql alters pos_receipt_items.qty in place with an exact INTEGER -> NUMERIC(12,2) cast. Existing IDs, quantities, foreign keys and indexes are preserved. No previous migration was modified. IF EXISTS supports partial module schemas which do not contain receipts; it does not create a missing production table. PostgreSQL may lock/rewrite the receipt item table; schedule rollout accordingly. No production database was accessed.

## Pricing, discounts, tax and tender

Catalog productPrice supplies the default price and audit baseline. Authorized per-transaction custom prices are supported under the policy in [POS custom selling prices](pos-custom-selling-price.md). Catalog productDiscount is interpreted as a percentage, consistent with the receipt discountPercent contract. A supplied price must match the catalog or pass the shop-scoped override policy. Item discounts must match the catalog; omitted fields are calculated. Line total = price * qty * (1 - itemDiscount/100), rounded HALF_UP to two monetary decimal places. Subtotal is the sum of rounded line totals. Receipt discount is 0..100 percent; nonzero values require the authenticated OWNER/ADMIN role. Client staffRole never authorizes it. Receipt staff metadata is populated from authenticated identity.

Tax is calculated on the taxable subtotal after receipt discount, rounded HALF_UP to two decimals. Grand total = rounded discounted subtotal + tax. Supplied subtotal, taxAmount, grandTotal and changeAmount must exactly match the calculated amounts. Money must be nonnegative, fit NUMERIC(15,2), and have at most two nonzero decimal places. Explicit CASH tender must cover the total; change is cash minus grand total. For compatibility, omitted cashGiven means tender is untracked and change is zero. Non-CASH tender must be absent or zero, with zero change.

The original POS code had no authoritative regional tax rate or exemption configuration. Configure each taxable shop before rollout, using Spring properties such as:

    pos.receipts.shops.10.tax-rate-percent=5
    pos.receipts.shops.10.products.101.taxable=false

These values are examples, not regional tax advice. Default rate is zero; at positive rates products default to taxable unless explicitly exempted on the server. A supplied taxable flag must match server policy for a shop with positive tax. At zero rate the historical display flag is retained. Existing regional deployment settings must be mapped to these properties; Shop.region alone does not define a rate. No regional rate is inferred.

JWT/security filters, AccountContextService identity resolution, POS_REGISTER gates, plan checks, existing business restrictions and shop scoping remain unchanged.

Authorized custom unit prices are implemented. See [POS custom selling prices](pos-custom-selling-price.md) for the shop-scoped permission configuration, V66 audit migration, current price-validation behavior and frontend requirements. Unrestricted custom totals remain unsupported.

## API examples

Request (for product 101 stocked in Viss at catalog price 8000, no discount, zero tax):

```json
{
  "requestId": "binhlaig-checkout-101",
  "paymentMethod": "CASH",
  "subtotal": 2000,
  "taxAmount": 0,
  "discountPercent": 0,
  "grandTotal": 2000,
  "cashGiven": 5000,
  "changeAmount": 3000,
  "items": [{
    "productId": "101",
    "productName": "ကြက်သွန်နီ",
    "qty": 0.25,
    "price": 8000,
    "discountPercent": 0,
    "taxable": false,
    "lineTotal": 2000
  }]
}
```

POST response shape is unchanged (illustrative identifiers):

```json
{"id":42,"receiptNo":"R-...","status":"COMPLETED","grandTotal":2000.00,"createdAt":"2026-12-04T11:00:00Z"}
```

GET /api/pos/receipts/{receiptNo} continues returning the full receipt. Its items now contain numeric decimal qty:

```json
{"id":51,"productId":"101","barcode":null,"sku":"ONION","productName":"ကြက်သွန်နီ","qty":0.25,"price":8000.00,"discountPercent":0.00,"taxable":false,"lineTotal":2000.00}
```

No saleUnit/saleQuantity fields were added. Names, barcode and SKU are authoritative catalog snapshots.

## Compatibility and frontend work

- Existing integer JSON qty values remain valid. Java callers/builders must now use BigDecimal.ONE or BigDecimal.valueOf(n). Updated affected repository tests. Response qty may serialize as 1.00; JSON consumers must treat it as numeric, not require an integer token.
- Missing qty now fails rather than silently selling one. Previously accepted mismatched prices, totals, unauthorized receipt discounts or insufficient tender now fail deliberately. Cash values omitted by older clients remain supported.
- Equivalent qty spellings (1, 1.0, 1.00 and 0.25, 0.2500) have the same request fingerprint. Legacy integer fingerprints remain compatible. Other payload fields retain the original exact fingerprint contract. Reusing requestId with a changed payload conflicts; replay uses stored totals even if prices/availability later change.
- Next.js: recognize Viss aliases, accept whole Kyattha >=5, divide by 100 exactly once, retain numeric stock qty with two decimals, and never parseInt receipt/stock fields. Use decimal arithmetic or integer hundredths for cart calculations and match HALF_UP money rounding. Show available stock and Kyattha display without changing stored units. For count products enforce whole qty. Use server catalog prices/discounts and configured tax policy; refresh stale prices on rejection. Retain one requestId and the identical payload for payment retries. Start a new requestId for a changed cart. Render decimal quantities from receipt GET results. Use authenticated staff information; submitted staff metadata is ignored.
- Confirm discount percentage interpretation and tax/exemption settings with each deployed client before rollout. There was no documented independent POS pricing engine or override permission to reuse.

## Files

Created:
- src/main/java/com/binhlaig/pos/receipt/service/ReceiptQuantity.java
- src/main/java/com/binhlaig/pos/receipt/dto/ReceiptQuantitySerializer.java
- src/main/resources/db/migration/V65__pos_receipt_decimal_quantity.sql
- src/test/java/com/binhlaig/pos/receipt/service/DecimalReceiptTest.java
- docs/pos-decimal-quantity.md

Modified:
- src/main/java/com/binhlaig/pos/receipt/dto/ReceiptItemRequest.java
- src/main/java/com/binhlaig/pos/receipt/dto/ReceiptItemResponse.java
- src/main/java/com/binhlaig/pos/receipt/entity/PosReceiptItem.java
- src/main/java/com/binhlaig/pos/receipt/service/PosReceiptService.java
- src/test/java/com/binhlaig/pos/receipt/service/PosReceiptAvailabilityTest.java
- src/test/java/com/binhlaig/pos/modules/product/StockIntegrationTest.java
- src/test/java/com/binhlaig/pos/modules/product/StockMigrationTest.java
- src/test/java/com/binhlaig/pos/factory/costing/FactoryCheckoutSpringPostgresTest.java

Factory integration fixtures now select all Factory migrations plus V65; their partial schema does not contain the unrelated authentication/public catalog/Sheets tables required by later cross-module migrations. No tests were disabled.

## Verification

Final `mvnw.cmd clean test` with STOCK_TEST_URL set: BUILD SUCCESS, 587 discovered, 322 executed, 265 skipped by existing environment conditions, zero failures/errors. Separate PostgreSQL FactoryCheckoutSpringPostgresTest run: BUILD SUCCESS, 15 executed, zero failures/errors/skips. The disposable test container was stopped and removed after verification. Tests cover whole sales, 5/25/50/100 Kyattha, aliases, fractional balances and movements, minimum/zero/negative/null/scale/range errors, count units, insufficient stock, authoritative totals/discount/tax/cash/identity, shop scoping, unavailable/deleted products, duplicate IDs and requests, PostgreSQL concurrency and rollback, historical migration sums/IDs/FK/index preservation, and Factory mapping regression. Database tests use isolated PostgreSQL 17 databases in a disposable Docker container, never application credentials. Broader integration suites requiring other opt-in environments remain conditionally skipped by their existing annotations.
