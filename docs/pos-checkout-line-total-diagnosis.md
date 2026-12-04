# Receipt line-total incident diagnosis and error contract

Current permission behavior: [owner and cashier permission fix](pos-price-override-permission-fix.md) supersedes the earlier opt-in requirement. Owners and explicitly granted accounts no longer require a separate enabled=true setting; explicit enabled=false remains a kill switch.

## Search and confirmed findings

Before editing, the entire local spring_pos_api tree (including ignored files, excluding Git internals) was searched for the exact message `Inconsistent or unauthorized lineTotal` and request ID `b246c159-4b47-4024-af23-035fe5c026b1`. Neither had a literal source/log match. A broader search found PosReceiptService.same(BigDecimal supplied, BigDecimal expected, String field), which constructed the message as `"Inconsistent or unauthorized " + field`. createReceiptItemAndReduceStock called it as `same(item.getLineTotal(), lineTotal, "lineTotal")`. At inspection the throw used HTTP 400 / PRICE_TOTAL_MISMATCH.

The exact source-level condition is supplied lineTotal != the server-authorized calculated amount. However, this local branch already had customLineTotal support: a validated custom total was assigned to lineTotal before authorization and comparison. The shown customLineTotal=5000 and lineTotal=5000 cannot trigger that comparison failure when they arrive as shown. Missing permission would fail earlier with 403, not the reported lineTotal error.

Regression tests send the exact item JSON through Jackson and the receipt controller (with consistent receipt-level amounts). They verify that BigDecimal qty=0.5, customLineTotal=5000, saleUnit=KYATTHA, saleQuantity=50 and priceOverride=true all bind correctly. Authorized checkout produces 5000, stock 1.00 -> 0.50, original price 4500 and effective price 10000. Removing customLineTotal reproduces a mismatch with expected=2250 and submitted=5000. This demonstrates the failure mechanism but does not prove that the field was absent in the incident.

No serving process/artifact or server request log was identified for this request ID. A stale/different deployed backend or a different on-wire payload remains a possibility, not a confirmed cause. Rebuild/restart the actual serving backend with the reviewed local changes and normal Flyway deployment, and inspect its request/response for this ID before attributing the incident to deployment or frontend serialization. No production database was queried, and no transaction outcome for that historical request is asserted.

## Changes in this fix

- PosReceiptService.same now throws a typed HTTP 409 PRICE_TOTAL_MISMATCH with field, submittedAmount and expectedAmount. It still compares the approved actual amount; it does not disable validation or overwrite an approved total with the catalog total.
- ReceiptPricingException carries mismatch diagnostics and registers a Spring transaction completion observer when rethrown through the checkout transaction.
- GlobalExceptionHandler retains the existing error envelope and stable codes, adds diagnostics, and distinguishes confirmed rollback from an uncertain outcome for POST /api/pos/receipts.
- Unknown runtime/commit/rollback failures on the receipt POST return sanitized 503 CHECKOUT_OUTCOME_UNKNOWN; concurrent-update errors remain 409 but do not claim rollback. Other API routes retain their previous generic error handling.
- No quantity, authorization, deduction, idempotency, audit or reporting logic was bypassed. Existing locked, shop-scoped checkout and separate prices on repeated products remain intact.

## Outcome contract

A ReceiptPricingException reports checkoutOutcome=REJECTED and transactionOutcome=ROLLED_BACK only after Spring calls afterCompletion(STATUS_ROLLED_BACK). With no transaction observer, STATUS_UNKNOWN, or an unexpected commit, both fields remain UNKNOWN. A rollback failure replaces the original pricing error with the transaction failure; it receives the uncertain-failure response rather than a false rejection/rollback claim. Tests cover the actual Spring transaction lifecycle including simulated rollback failure, and real PostgreSQL rollback through the service proxy.

Example confirmed mismatch after rollback:

```json
{
  "code":"PRICE_TOTAL_MISMATCH",
  "error":"PRICE_TOTAL_MISMATCH",
  "message":"Submitted lineTotal does not match the authorized amount",
  "field":"lineTotal",
  "submittedAmount":2250,
  "expectedAmount":5000,
  "checkoutOutcome":"REJECTED",
  "transactionOutcome":"ROLLED_BACK",
  "path":"/api/pos/receipts",
  "timestamp":"..."
}
```

An uncertain failure uses checkoutOutcome=UNKNOWN, transactionOutcome=UNKNOWN and asks the client to retry with the same requestId and unchanged payload. A missing outcome field in another existing error response must not be interpreted as proof of rollback. Network timeouts/lost responses are also uncertain; a successful commit may have occurred. Do not issue a fresh payment requestId merely because the response was lost. Existing requestId replay is the reconciliation mechanism and prevents duplicate deduction/receipt creation. A requestId conflict can refer to a previously completed different payload; it is not proof that the original payment failed.

| Pricing code | HTTP |
|---|---|
| PRICE_OVERRIDE_NOT_ALLOWED | 403 |
| INVALID_CUSTOM_PRICE | 400 |
| PRICE_TOTAL_MISMATCH | 409 |
| INVALID_SALE_QUANTITY | 400 |

## Existing API and permissions (unchanged)

Use POST /api/pos/receipts with qty in the stock unit. For the supplied item, send consistent root amounts: subtotal=5000, taxAmount=0, discountPercent=0, grandTotal=5000; for CASH 6000, changeAmount=1000. Actual tax/discount settings still apply; taxable=false requires zero tax or the configured product exemption.

```json
{
  "productId":"23",
  "productName":"အာလူး",
  "qty":0.5,
  "price":4500,
  "saleUnit":"KYATTHA",
  "saleQuantity":50,
  "customLineTotal":5000,
  "priceOverride":true,
  "discountPercent":0,
  "taxable":false,
  "lineTotal":5000
}
```

The authenticated shop must opt in (replace 10 with its real ID):

```properties
pos.receipts.shops.10.price-override.enabled=true
pos.receipts.shops.10.price-override.max-unit-price=1000000.00
pos.receipts.shops.10.price-override.max-line-total=1000000.00
```

For this example, the effective-unit ceiling must allow 10000 and the line-total ceiling must allow 5000. Enabled authenticated USER/ADMIN owners may override. Staff/managers require an explicit same-shop permission. Owners grant/revoke with PUT /api/pos/price-override-permissions/{internalStaffAccountId} and {"allowed":true/false}. Deployment staff-ids bootstrap grants remain supported, with explicit database revocations taking precedence. Client staffRole and priceOverride flags provide no authority. See pos-editable-selling-prices.md for the full contract.

## Files and migrations

Changed in this fix:

- src/main/java/com/binhlaig/pos/receipt/service/PosReceiptService.java
- src/main/java/com/binhlaig/pos/receipt/service/ReceiptPricingException.java
- src/main/java/com/binhlaig/pos/common/GlobalExceptionHandler.java
- src/test/java/com/binhlaig/pos/receipt/service/DecimalReceiptTest.java
- src/test/java/com/binhlaig/pos/modules/product/StockIntegrationTest.java
- src/test/java/com/binhlaig/pos/receipt/service/CheckoutOutcomeTest.java (new)
- docs/pos-checkout-line-total-diagnosis.md (new)
- docs/pos-editable-selling-prices.md (updated status/outcome reference)

ReceiptItemRequest already had the four optional fields and BigDecimal qty; no DTO change was required. No new migration is required for this fix. Existing V65 decimal qty, V66 price audit and V67 custom-total/permission migrations from the prior local implementation remain required for deployment; none was modified here. The working tree still contains earlier uncommitted work. No commit/push was made.

## Verification

Maven wrapper clean test with disposable PostgreSQL: BUILD SUCCESS, 627 discovered, 362 executed, 265 conditionally skipped, zero failures/errors. This includes 79 receipt unit/API tests, four transaction-outcome tests, 24 PostgreSQL stock tests and six PostgreSQL migration tests. Separate FactoryCheckoutSpringPostgresTest: 15 passed, zero failures/errors/skips. git diff --check passed. The disposable database container was removed after verification.
