# POS price override permission fix

## Confirmed root cause and incident limits

The complete local tree was searched for POS_PRICE_OVERRIDE, PRICE_OVERRIDE_NOT_ALLOWED and request ID b90cddd2-c24d-4dc5-94a6-3d748ac0949a. The rejection originates in PosPriceOverridePolicy.authorize(Product, BigDecimal, String).

The old predicate required all of: matching shop, supported business type, price-override.enabled=true, and either owner status or a staff grant. Crucially, enabled defaulted to false. Therefore a valid shop owner was denied when the per-shop property was absent. Even an owner-managed explicit staff grant was ineffective without the separate deployment opt-in. No price-override settings were found in local application properties or local .env files.

A second gap affected USER/CASHIER accounts. The application supports USER accounts with database role CASHIER as well as STAFF logins. The old permission lookup and owner API supported only staff_id, so a cashier logged in as USER had no typed grant path.

The failing JWT/current account and its server request log were not available in this local repository. This fix proves and corrects those policy defects; it does not invent the identity or configuration of that historical request. The authenticated self-inspection endpoint below reports the actual session's decision reason.

## Authorization after the fix

- USER accounts with the current database role ADMIN are owners in this project's existing AccountContextService model. They can override in their own supported shop without a grant row or opt-in setting.
- STAFF accounts, including managers and cashiers, need an explicit owner-managed database grant or the existing deployment staff-ids bootstrap grant. A staff role label of ADMIN, OWNER or MANAGER never confers owner authority.
- USER/CASHIER accounts need a separate owner-managed user_id grant. A grant for STAFF 17 cannot authorize USER 17, or vice versa.
- Explicit database revocations override bootstrap grants. Missing staff/cashier grants deny access.
- Missing price-override.enabled now defaults to true, but only owners and granted accounts are authorized. Explicit enabled=false remains a server-controlled shop kill switch.
- Product/shop ownership, supported SUPERMARKET/FASHION/FRUIT/BOTH business types, Factory inventory restrictions, price ceilings, checkout POS_REGISTER gates and plan checks remain intact.
- No staffRole, priceOverride or frontend permission field is used to authorize a change.

## Inspect the actual session

Using the same Bearer token as checkout:

```http
GET /api/pos/price-override-permissions/me
Authorization: Bearer <current token>
```

Owner example:

```json
{"shopId":10,"accountType":"USER","accountId":7,"owner":true,"enabled":true,"allowed":true,"reason":"ALLOWED","source":"OWNER"}
```

An ungranted staff/cashier has allowed=false and reason=ACCOUNT_GRANT_REQUIRED. An explicit revocation reports PERMISSION_REVOKED; an explicit shop kill switch reports SHOP_DISABLED; an unsupported shop reports BUSINESS_TYPE_NOT_SUPPORTED. The returned shop/account derive only from the authenticated principal. Query parameters cannot select another identity. This endpoint reports override policy eligibility, not a guarantee that every product/price or checkout passes all feature, stock and monetary checks.

A 403 receipt error retains code=PRICE_OVERRIDE_NOT_ALLOWED and now includes permissionReason. Product shop mismatches report PRODUCT_SHOP_MISMATCH within the policy (normal checkout already rejects cross-shop products before reaching it). No other shop's account/grant data is exposed.

If the UI displays Owner but me reports accountType=STAFF, that is a staff session, not the owner's USER/ADMIN account. Either grant that staff account permission or sign in using the real owner account. Do not change roles based on a frontend label.

## Owner grant and revoke APIs

The existing owner-only API is reused. Only AccountContextService.requireOwner may manage either account type; managers/cashiers cannot grant themselves permission. Authenticated shop and granting owner are always server-derived. Target account existence, role and shop are checked under locking.

List explicit decisions in the owner's shop:

```http
GET /api/pos/price-override-permissions
```

Grant or revoke a STAFF account using its internal staff.id (not its display staffId):

```http
PUT /api/pos/price-override-permissions/17
Content-Type: application/json

{"allowed":true}
```

Grant or revoke an existing USER/CASHIER account using users.id:

```http
PUT /api/pos/price-override-permissions/users/29
Content-Type: application/json

{"allowed":true}
```

Use allowed=false to revoke. Successful PUT returns 204. GET includes staff_id and user_id; exactly one is non-null for each row. Cross-shop target IDs are rejected. Both mutation paths take the same shop advisory lock used by checkout, making revocation effective for subsequent transactions after commit.

## Configuration and existing accounts

No permission migration or manual grant is needed for an existing valid USER/ADMIN owner. The default bug is corrected in code. Remove an old unintended enabled=false or set enabled=true for the real shop ID if appropriate, then restart/reload server configuration. Explicit false intentionally continues to deny everyone in that shop.

Optional settings (replace 10 with the actual authenticated shop ID):

```properties
# Optional; true is now the default, false explicitly disables overrides for this shop.
pos.receipts.shops.10.price-override.enabled=true
pos.receipts.shops.10.price-override.max-unit-price=1000000.00
pos.receipts.shops.10.price-override.max-line-total=1000000.00
# Optional bootstrap STAFF grants only; explicit database false decisions take precedence.
pos.receipts.shops.10.price-override.staff-ids=17,23
```

For 50 Kyattha sold at a total of 5000, the unit-price ceiling must allow the effective 10000 and the total ceiling must allow 5000. No monetary limit was removed.

V68__pos_price_override_user_accounts.sql is required before deploying the new code. It adds user_id to the existing permission table, preserves every staff grant/revocation, replaces the staff-only primary key with typed unique constraints, and enforces exactly one positive account ID per row. It does not grant any cashier permissions automatically or modify receipt/product data. Previous V65-V67 migrations are unchanged and still required. No production database was accessed or migrated.

## JWT, refresh and login

POS_PRICE_OVERRIDE is not read from JWT permission claims. JwtAuthFilter validates the signed token and persistent session, loads the current user/staff record, and constructs AccountPrincipal. AccountContextService resolves the account and shop again; PosPriceOverridePolicy reads live database grants on each new override request. There is no grant cache.

Grant/revoke changes therefore take effect using the same existing valid token: no logout, login, refresh or replacement JWT is needed. A configuration/code deployment requires the normal server restart/reload. If the frontend caches permissions, fetch me again after a permission update. Expired/revoked sessions still require normal authentication; switching from a staff session to the owner's account requires the correct owner login.

## Confirmed rejection and payment safety

For receipt pricing exceptions the existing Spring transaction-completion observer remains authoritative. The response now explicitly includes confirmedRejection=true only after afterCompletion(STATUS_ROLLED_BACK), together with checkoutOutcome=REJECTED and transactionOutcome=ROLLED_BACK. Without that confirmation it is false, with UNKNOWN outcomes. Commit/rollback failures and lost responses must not be treated as confirmed rejection. The frontend should unlock on confirmedRejection === true, not merely on HTTP 403 or a message string. Other response types without the field are not confirmations.

Completed requestId retries still replay their saved response after a grant revocation. That is retrieval of an existing completed payment, not a new authorized sale. Replaying never deducts stock again. New request IDs observe revocation; changed payloads under an existing ID conflict. On uncertain outcomes, retry the same requestId with the original unchanged payload.

customLineTotal, decimal qty, stock locks, shop isolation, receipt calculations, original/effective price audit and product master prices remain unchanged. The 50 Kyattha / 5000 regression still deducts exactly 0.50 Viss and preserves the original 4500 product price.

## Files changed in this fix

- PosPriceOverridePolicy.java: implicit owner authority, default-enabled eligibility for explicit grants, typed USER/STAFF lookups and decision diagnostics.
- PosPriceOverridePermissionService.java: user cashier grant/revoke and typed grant listing; existing owner-only staff management retained.
- PosPriceOverridePermissionController.java: user-account grant route and authenticated me route.
- ReceiptPricingException.java and GlobalExceptionHandler.java: permissionReason and confirmedRejection indicator.
- V68__pos_price_override_user_accounts.sql (new): compatible typed account grants.
- PosPriceOverridePermissionTest.java and DecimalReceiptTest.java: default owner access, explicit denials, revocation, account type and API diagnostics.
- StockIntegrationTest.java: same-principal live grants, revocations, confirmed 403 rollback, no duplicate deduction and typed account isolation.
- StockMigrationTest.java: upgrade preserves staff decisions and isolates equal USER/STAFF numeric IDs.
- FactoryCheckoutSpringPostgresTest.java: include V68 in the isolated migration fixture.
- docs/pos-price-override-permission-fix.md (new) and references from earlier price documentation.

Earlier local uncommitted work is preserved. No commit or push was made.

## Verification results

- Maven wrapper clean test with disposable PostgreSQL: BUILD SUCCESS; 633 discovered, 368 executed, 265 conditionally skipped; zero failures/errors.
- PostgreSQL stock integration: 25 passed; migration tests: 6 passed. Receipt tests: 79 passed; permission tests: 10 passed; transaction-outcome tests: 4 passed.
- Separate FactoryCheckoutSpringPostgresTest: 15 passed, zero failures/errors/skips.
- git diff --check passed. The isolated PostgreSQL 17 container was removed after testing; no application/production database was modified.
