# Mini Shop editable unit prices and custom weight totals

Current permission behavior: [owner and cashier permission fix](pos-price-override-permission-fix.md) supersedes the earlier opt-in requirement. Owners and explicitly granted accounts no longer require a separate enabled=true setting; explicit enabled=false remains a kill switch.

POST /api/pos/receipts is unchanged. Decimal quantities, transactional stock services, requestId replay, authenticated shop isolation, POS_REGISTER checks and plan limits remain in place. Product catalog prices are never changed during checkout.

## Request contract

Existing integer/decimal qty and editable items[].price continue to work. Omitted price uses the catalog. A differing per-unit price needs POS_PRICE_OVERRIDE, including ordinary count-based sales. Negative/unsupported prices and zero custom unit prices are rejected. Existing zero-priced catalog items retain their behavior.

Optional item fields:

| Field | Meaning |
|---|---|
| customLineTotal | Positive actual line amount for a weight product, after item discount and before receipt discount/tax. Stored exactly; never recomputed from rounded effective unit price. |
| saleUnit | STOCK, KYATTHA or a matching stock unit/recognized Viss alias. Case-insensitive. |
| saleQuantity | Required together with saleUnit; must represent exactly qty in the original stock unit. |
| priceOverride | Optional client intent/display flag. It never grants permission or suppresses authorization, even when false. |

STOCK requires saleQuantity = qty. KYATTHA (or ကျပ်သား) is allowed only for products stocked in Viss (ပိဿာ, ပိသာ, viss), requires a whole saleQuantity >= 5, and requires saleQuantity / 100 = qty exactly. The backend validates conversion but deducts qty directly, without dividing it again. Other stock units do not receive Viss conversion. Both metadata fields may be omitted for existing clients. Missing only one, invalid quantities and mismatches are rejected. Qty remains positive NUMERIC(12,2), with the 0.05 Viss minimum and count-unit whole-number validation.

customLineTotal is supported for recognized weight stock units (Viss, Kyattha, kg/g and kilogram/gram aliases); normal count sales use items[].price. In total mode, price may be omitted or must equal the authoritative catalog reference. Do not combine a different unit-price override with customLineTotal. A custom total different from the normal discounted catalog amount requires permission. An unchanged custom total requires no permission. The custom total is final at item level; catalog item discount is not subtracted a second time. Receipt-level discounts and configured taxes still apply using the existing rules.

Each repeated product line retains its own quantity, actual unit price/total and audit snapshot. Different authorized prices and totals are supported. Combined stock demand is checked while all products are pessimistically locked before deduction. Existing Factory-mapped inventory continues through its warehouse ledger and does not accept price overrides.

## Example

Catalog product 23: အာလူး, unit ပိသာ, catalog price 4500, stock 1.00. Zero tax and discounts:

```json
{
  "requestId":"potato-sale-001",
  "paymentMethod":"CASH",
  "subtotal":5000,
  "taxAmount":0,
  "discountPercent":0,
  "grandTotal":5000,
  "cashGiven":6000,
  "changeAmount":1000,
  "items":[{
    "productId":"23",
    "qty":0.50,
    "price":4500,
    "saleUnit":"KYATTHA",
    "saleQuantity":50,
    "customLineTotal":5000,
    "priceOverride":true,
    "lineTotal":5000,
    "discountPercent":0,
    "taxable":false
  }]
}
```

POST response shape remains unchanged (illustrative identifiers):

```json
{"id":1001,"receiptNo":"R-...","status":"COMPLETED","grandTotal":5000.00,"createdAt":"2026-12-04T12:00:00Z"}
```

The product retains price 4500 and stock becomes 0.50. GET /api/pos/receipts/{receiptNo} includes item snapshots such as:

```json
{
  "productId":"23",
  "qty":0.50,
  "price":10000.00,
  "originalUnitPrice":4500.00,
  "normalLineTotal":2250.00,
  "customLineTotal":5000.00,
  "lineTotal":5000.00,
  "effectiveUnitPrice":10000.000000000000,
  "priceDifference":2750.00,
  "saleUnit":"kyattha",
  "saleQuantity":50.00,
  "priceOverridden":true,
  "priceOverrideUserId":7,
  "priceOverrideStaffId":null,
  "priceOverriddenAt":"2026-12-04T12:00:00Z"
}
```

normalLineTotal is catalog price * stock qty rounded HALF_UP to two places, before item discounts. priceDifference is actual lineTotal minus that gross baseline. effectiveUnitPrice is actual lineTotal / qty rounded HALF_UP to 12 decimal places for audit/display. In custom-total mode the existing price column contains this effective unit price rounded to two places for compatibility. In ordinary per-unit mode price retains the approved pre-item-discount unit price. Revenue reports must use stored lineTotal and receipt totals, not reconstruct totals from price * qty. Repeating effective prices can require rounding, while the actual custom total remains exact.

All money input uses at most two nonzero decimal places and fits NUMERIC(15,2). No float/double calculations are used. Receipt subtotal sums actual line amounts. Existing owner-only receipt discounts, tax/exemption settings, explicit CASH coverage and computed change validation are preserved. Omitted tender remains supported for legacy clients that do not track cash.

## Permissions and owner management

Reuses POS_PRICE_OVERRIDE and AccountContextService. No submitted staff ID/name/role or priceOverride flag authorizes a change. The account is resolved from the validated JWT/session; staff labels including MANAGER or ADMIN never become owner authority.

Server deployment opt-in (replace 10 with the authenticated shop's real ID):

```properties
pos.receipts.shops.10.price-override.enabled=true
pos.receipts.shops.10.price-override.max-unit-price=1000000.00
pos.receipts.shops.10.price-override.max-line-total=1000000.00
# Optional bootstrap grants; owner-managed database decisions take precedence.
pos.receipts.shops.10.price-override.staff-ids=17,23
```

Disabled is the default. Enabled USER/ADMIN shop owners may override. Managers/cashiers require an explicit shop-scoped staff grant. Overrides remain scoped to SUPERMARKET/FASHION/FRUIT/BOTH shops and ordinary POS inventory. Restaurant and Factory pricing APIs are unchanged. Both configured ceilings default to the monetary database limit; choose appropriate business ceilings. The effective-unit ceiling is checked by exact multiplication, avoiding division-rounding bypasses.

Authenticated shop owners manage staff permissions through:

```http
GET /api/pos/price-override-permissions
PUT /api/pos/price-override-permissions/17
Content-Type: application/json

{"allowed":true}
```

PUT returns 204. Use allowed=false to revoke. The path ID is staff.id, the internal staff account primary key, not its display staffId. Only AccountContextService.requireOwner can manage grants; managers cannot grant themselves or others permission. The server derives shop and granting owner, verifies that staff belong to that shop, checks POS_REGISTER and records the granting owner and update timestamp. GET lists persisted explicit grant/revoke records for that shop; deployment bootstrap grants are not synthesized in this list.

Explicit false records take precedence over the bootstrap allowlist. Shop-wide disabled configuration takes precedence over all staff grants. Permission updates acquire the same shop advisory lock as checkout; new checkouts observe committed revocations. Completed idempotent payment replays still return their original receipt after revocation, without a new deduction.

## Structured errors

The existing error envelope is retained with stable code and error fields plus a human-readable message:

```json
{"code":"PRICE_OVERRIDE_NOT_ALLOWED","error":"PRICE_OVERRIDE_NOT_ALLOWED","message":"POS_PRICE_OVERRIDE permission required","path":"/api/pos/receipts","timestamp":"..."}
```

| Code | HTTP | Meaning |
|---|---|---|
| PRICE_OVERRIDE_NOT_ALLOWED | 403 | Missing grant, disabled shop policy, unsupported shop/Factory inventory |
| INVALID_CUSTOM_PRICE | 400 | Nonpositive custom amount, unsupported precision/range, ceiling violation or unsupported custom-total product |
| PRICE_TOTAL_MISMATCH | 409 | Submitted line/receipt total or price reference differs from the server amount |
| INVALID_SALE_QUANTITY | 400 | Invalid qty, unit, metadata pair, minimum or conversion |
| INSUFFICIENT_STOCK | 409 | Combined Mini Shop stock demand exceeds available stock |

Authentication/session errors remain 401. Cross-shop or unknown product IDs retain the same generic error and do not disclose other shops' products. A reused requestId with a changed payload remains 409 under the existing idempotency contract.

## Persistence and compatibility

V67__pos_custom_line_totals_and_permissions.sql adds nullable custom_line_total, normal_line_total, effective_unit_price, price_difference, sale_unit and sale_quantity columns, updates the receipt audit consistency constraint for total-price mode, and creates pos_price_override_permissions. Monetary snapshots use NUMERIC(15,2), effective unit price NUMERIC(30,12), and sale quantity NUMERIC(14,2) to accommodate Kyattha quantities. The receipt IDs, relationships, existing totals and legacy audit fields remain unchanged. Historical new fields remain null; they are not backfilled from today's catalog. V65 and V66 are unchanged and precede V67. No production database was accessed.

The permission table has a (shop_id,staff_id) primary key, an authenticated granting-owner snapshot and timestamp. Staff existence/shop ownership is checked under row lock by the owner service; audit/grant records do not cascade when accounts are deleted. Ordinary checkout still uses StockService and StockRequestService. There is no second stock-deduction path.

New optional request fields are omitted when null during serialization, preserving earlier raw/canonical fingerprints for old payloads. Existing POS numeric normalization makes equivalent decimal spellings identical, and changed amounts/quantities/metadata conflict. The original raw fingerprint fallback remains supported. Preserve exact original formatting when retrying payments completed before numeric normalization was introduced, since those old records do not retain request JSON. Receipt replay happens before product or price revalidation.

No frontend files were edited. The frontend must send customLineTotal and matching lineTotal/receipt totals for edited weight totals, use STOCK or KYATTHA metadata consistently, avoid double conversion, and keep the request ID/payload unchanged for retries. Send a new request ID for a changed cart. Use the owner permission API to authorize managers/cashiers and handle the structured codes. Render stored historical amounts; never infer authorization from the client flag or a displayed role.

## Changed files in this task

- ReceiptItemRequest.java: optional request fields, omitted when null for retry compatibility.
- ReceiptQuantity.java: stock/sale-unit and conversion validation; structured quantity errors.
- PosReceiptService.java: custom totals, effective-price audit, combined stock checks, separate prices per line and structured pricing/stock failures.
- PosPriceOverridePolicy.java: total/effective-unit ceilings and persisted staff decisions.
- PosReceiptItem.java and ReceiptItemResponse.java: additional pricing/sale audit snapshots.
- ReceiptPricingException.java (new) and GlobalExceptionHandler.java: stable error codes in the existing envelope.
- PosPriceOverridePermissionService.java and PosPriceOverridePermissionController.java (new): owner-only grant/revoke/list.
- V67__pos_custom_line_totals_and_permissions.sql (new): additive schema and permission records.
- DecimalReceiptTest.java, StockIntegrationTest.java, StockMigrationTest.java, FactoryCheckoutSpringPostgresTest.java: new behavior and updated fixture wiring.
- PosPriceOverridePermissionTest.java (new): owner management, scoped grants and explicit revocation.
- docs/pos-editable-selling-prices.md (new), plus links from prior pricing documentation.

Earlier uncommitted decimal/unit-price work remains in the working tree. No commit or push was made. Build and PostgreSQL verification results are recorded in the implementation handoff.

## Verification results

- Maven wrapper clean test: BUILD SUCCESS; 619 discovered, 354 executed, 265 conditionally skipped; zero failures/errors.
- PostgreSQL stock integration: 24 passed; migrations: 6 passed.
- Receipt unit/API tests: 75 passed; permission tests: 5 passed (including real account resolution rejecting forged staff owner authority).
- Separate FactoryCheckoutSpringPostgresTest: 15 passed, zero failures/errors/skips.
- git diff --check passed. PostgreSQL 17 ran in a disposable local Docker container, removed after verification. No application/production database was accessed.

For exact payload binding, mismatch diagnostics and confirmed-versus-unknown transaction outcomes, see [receipt incident diagnosis](pos-checkout-line-total-diagnosis.md).
