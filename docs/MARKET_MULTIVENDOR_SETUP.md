# Binhlaig Market multi-vendor foundation

One shared Spring Boot application and PostgreSQL database serve POS and Market. Storefront registration needs no restart. POS data, stock, staff and sessions remain authoritative. Market repositories use parameterized JDBC, matching the repository's JDBC modules, with small explicit response records rather than exposing JPA entities.

## Relationships and eligibility

`shops.id` → `market_shops.shop_id` is one to one. `market_shops.id` → `market_publications.market_shop_id` is one to many. Publications also carry `shop_id`: composite foreign keys to `(market_shops.id,shop_id)` and `(products.id,shop_id)` prevent cross-tenant associations, including direct SQL writes. A unique `(market_shop_id,product_id)` makes publication updates idempotent.

`market_customers.auth_subject` uniquely identifies a Better Auth account across all stores. Email is deliberately not unique and is never an identity-linking key. `market_audit_events` records owner ID, shop ID, operation, optional product ID and timestamp in the same transaction as merchant writes.

New stores default to `ACTIVE` but **unpublished**. Market status is independently `ACTIVE`, `INACTIVE` or `SUSPENDED`; merchants cannot change status. A public store must be active and published, its POS shop must be ACTIVE/TRIAL and unexpired in that shop's timezone, and POS products must be enabled. Missing feature rows follow the existing default of products enabled. Publishing and normal store changes also invoke `PlanLimitService` and `ShopFeatureService`.

Currency must match both region (MYANMAR→MMK, JAPAN→JPY, THAILAND→THB) and an existing `shop_settings.currency_code`. If no settings row exists, region is authoritative. A later mismatch immediately hides the public store until corrected. Prices use the existing `products.product_price` BigDecimal, without conversion. Display price is the POS base selling price; this phase does not calculate checkout discounts or totals.

Public products require a matching publication and tenant, positive `product_quantity_amount`, positive price, nonblank name/unit, `available_for_sale=true`, and no `deleted_at`. Every detail/list/category query rechecks these predicates and store eligibility. Public DTOs omit costs, notes, supplier/owner/staff data, addresses and exact quantities.

## Configuration

```dotenv
MARKET_ENABLED=false
MARKET_BRIDGE_SECRET=
```

Enable explicitly after configuring a dedicated standard Base64 secret decoding to **exactly 32 random bytes**. Never reuse POS or Office signing keys. Invalid, missing, reused or disabled configuration makes authenticated Market operations fail closed with 503. POS continues to work. No `MARKET_SHOP_ID` or `MARKET_CURRENCY` exists. Compose forwards the two Market variables; local Java processes must receive them as environment variables (`.env` alone is not automatically loaded by Spring).

Provision the key with your secret manager or PowerShell:

```powershell
$marketKeyBytes = [byte[]]::new(32)
[System.Security.Cryptography.RandomNumberGenerator]::Fill($marketKeyBytes)
$env:MARKET_BRIDGE_SECRET = [Convert]::ToBase64String($marketKeyBytes)
$env:MARKET_ENABLED = 'true'
# Transfer the same key securely to the Next.js SERVER environment.
```

## Flyway

V81 adds `market_shops`, `market_customers`, `market_publications`, and `market_audit_events`, the product tenant candidate key, and indexes for visibility/tenant lookups and audit history. V1–V80 are unchanged. Back up the database, validate existing Flyway history, test on a restored staging copy, then let normal application startup apply V81 with `JPA_DDL_AUTO=none`. The product unique constraint may lock a large products table while building; schedule an appropriate deployment window. No production database was migrated during development.

No single-shop Market module, configuration, customer table or publication migration exists in this checkout's V1–V80. Consequently there is no legacy Market data migration to execute. If a deployment has out-of-band legacy Market tables, do **not** run V81 blindly or drop those tables: inventory the schema and write a deployment-specific subsequent migration. Derive associations only from authoritative `products.shop_id`, retain customer IDs, and quarantine ambiguous rows unpublished for operator review. This implementation does not guess external schema layouts.

## API and errors

See [merchant](MARKET_MERCHANT_API.md), [customer](MARKET_CUSTOMER_API.md), and [frontend integration](MARKET_FRONTEND_INTEGRATION.md).

Market errors have `{ "status": 409, "code": "CONFLICT", "message": "..." }`. Expected statuses: 200 success, 201 store created, 400 INVALID_REQUEST, 401 UNAUTHORIZED, 403 FORBIDDEN / FEATURE_DISABLED, 404 NOT_FOUND, 405 METHOD_NOT_ALLOWED, 409 CONFLICT, 503 MARKET_UNAVAILABLE. Merchant security failures use the same JSON structure before a controller executes. Raw database errors are not exposed. Missing store and hidden store return 404. Duplicate storefront/slug and incompatible currency return 409.

## Local validation

```powershell
.\mvnw.cmd -DskipTests compile
.\mvnw.cmd test
# Only use a disposable local database named market_test:
$env:MARKET_TEST_URL='jdbc:postgresql://127.0.0.1:55489/market_test'
$env:MARKET_TEST_PASSWORD='<test password>'
.\mvnw.cmd '-Dtest=Market*Test' test
```

`MarketPostgresTest` creates random `market_test_<uuid>` schemas, baselines minimal historical POS contracts at V80, applies V81 through Flyway, and removes only those schemas. It does not bootstrap the entire historical schema: older migrations depend on Hibernate-era tables. Tests cover real PostgreSQL catalog queries, tenant foreign keys, merchant mutations/audits, visibility, currency, concurrent slugs, and concurrent customer upserts. Security tests exercise the actual Market/POS filters and security chains using MockMvc, with mocked POS account/session dependencies. JWT verifier tests use real signed assertions. Historical modules' PostgreSQL tests require their separately documented test services/environment variables.

The existing 29-test `SessionIntegrationTest` was also run against a separate disposable `session_test` database. Its isolated configuration now imports the existing Notes public filter and receipt price-override policy that the current POS configuration requires. Prepare an empty `sheet` schema in that disposable database for the globally scanned Sheet JPA entity, then set `SESSION_TEST_URL=jdbc:postgresql://127.0.0.1:55489/session_test` to enable it. Never point that create/drop fixture at an application database.

## Query and concurrency review

Catalog reads project only allowed columns and join eligibility in SQL; there are no per-product entity loads or N+1 relationships. Lists use a count and bounded page query; product lists add one store lookup. Sorting is stable by numeric ID; categories sort by category. Concurrent writes serialize on the existing POS shop row, with a tenant product row lock for publication. Unique constraints arbitrate competing shops registering a slug. Customer synchronization uses PostgreSQL `INSERT ... ON CONFLICT ... RETURNING`.

Substring search is literal, case-insensitive (`strpos`); it can scan eligible shop rows or a tenant's candidate products. Measure EXPLAIN ANALYZE on representative staging volumes; add a dedicated search index/service only when justified. Maximum size is 100, default 24, page is 0–100000. Counts and page contents can change under concurrent inventory/catalog writes; they are not snapshot reservations.

## Production review checklist

- Restore a representative backup in staging and validate migration locks and rollback/recovery procedures.
- Configure HTTPS, trusted reverse proxies, request limits and bridge rate limiting. Bridge chains intentionally offer no browser CORS access.
- Store secrets only on backend servers; keep POS, Office and Market keys separate; rotate via coordinated server deployment.
- Verify Better Auth Google login and verified-email behavior end to end; never mint assertions from browser-provided identity fields.
- Verify real POS owner login/session revocation, shop suspension/expiration and permissions with both frontends.
- Exercise two merchant tenants and MMK/JPY/THB product displays; confirm hidden products disappear from all routes.
- Monitor authentication failures and durable audit events; avoid logging JWTs, secrets or customer claims.
- Load-test catalog queries on production-scale staging data and review public images for privacy.

This phase does not implement orders, inventory reservations/deductions, payments, settlements or fulfillment. Short-lived bridge assertions can be replayed within their lifetime; no nonce store is provided. Global super-admin impersonation and delegated staff Market permissions are not introduced: only an authoritative tenant-bound ADMIN user can manage that tenant. External frontend repositories are not changed here. Staging deployment, full historical database upgrade rehearsal and real Google OAuth integration remain release gates.
