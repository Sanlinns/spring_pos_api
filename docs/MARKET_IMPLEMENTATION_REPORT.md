# Local implementation delivery

The implementation uses the existing backend and POS shop/product IDs, adds one database-configured Market storefront per tenant, and separates POS merchant authorization from catalog/customer bridge authentication. New storefronts start unpublished. Database constraints enforce publication tenant ownership, and customer upserts identify accounts by Better Auth subject across shops.

V81 is additive; no earlier migration was edited. No application/production database was accessed, no push or deployment was performed, and no order/payment/inventory mutation workflow was added. Only disposable local PostgreSQL test databases were used during validation.

## Endpoints

| Method | Path | Authentication |
|---|---|---|
| GET | `/api/market/merchant/store` | POS owner ADMIN |
| POST | `/api/market/merchant/store` | POS owner ADMIN |
| PATCH | `/api/market/merchant/store` | POS owner ADMIN |
| PATCH | `/api/market/merchant/store/publication` | POS owner ADMIN |
| GET | `/api/market/merchant/products` | POS owner ADMIN |
| PUT | `/api/market/merchant/products/{productId}/publication` | POS owner ADMIN |
| POST | `/api/market/customer/me` | Market customer bridge |
| GET | `/api/market/shops` | Market catalog bridge |
| GET | `/api/market/shops/{slug}` | Market catalog bridge |
| GET | `/api/market/shops/{slug}/products` | Market catalog bridge |
| GET | `/api/market/shops/{slug}/categories` | Market catalog bridge |
| GET | `/api/market/shops/{slug}/products/{productId}` | Market catalog bridge |

## Required frontend work

`binhlaig-shop`: implement the tenant owner's Online Store form, registration/editing, explicit store-publication control and per-product publication toggles using existing POS JWT/session handling. Never submit a tenant selector as authorization. Handle pagination, 404 registration state, 409 conflicts and 503 disabled state. See the exact ordered implementation steps in [frontend integration](MARKET_FRONTEND_INTEGRATION.md#required-binhlaig-shop-changes) and full [merchant examples](MARKET_MERCHANT_API.md).

`binhlaig-market`: discover shops, route by slug, replace global catalog/category/detail URLs with shop-scoped routes, parse the documented page envelopes, use each storefront's currency, and mint fresh server-only HS256 catalog/customer assertions. Synchronize verified Better Auth subjects through `/api/market/customer/me`. See [frontend contracts and signing example](MARKET_FRONTEND_INTEGRATION.md#required-binhlaig-market-changes) and [customer contract](MARKET_CUSTOMER_API.md). Neither frontend repository was edited.

## Release limitations

Actual Google OAuth/Better Auth plus both frontend applications, representative production-data migration rehearsal, and load testing are outstanding. Historical schema bootstrap is not part of V81. The checkout has no prior single-shop Market implementation; unknown out-of-band Market schemas need explicit investigation/migration before rollout. Delegated staff Market permission and global admin impersonation are not introduced. Assertions have no nonce replay store. No production-readiness claim is made.

## Validation

Validated locally on 2026-12-24 with Java 21.0.11, Spring Boot 3.5.10, the Maven wrapper, and an isolated PostgreSQL 16.14 container:

| Check | Result |
|---|---|
| `mvnw.cmd -q -DskipTests compile` | Passed |
| Final `mvnw.cmd verify` with MARKET_TEST_URL and SESSION_TEST_URL | BUILD SUCCESS; executable JAR packaged |
| Full final suite | 1,028 reported; **648 executed, 380 skipped; 0 failures, 0 errors** |
| Market tests in final suite | **20 passed**: 9 PostgreSQL, 7 security-chain, 4 JWT/configuration tests |
| Existing POS session integration suite | **29 passed**, including real PostgreSQL login/session/refresh/revocation and staff product/receipt flows |
| `git diff --check` | Passed |

The final verify run completed at 22:09:32 Asia/Tokyo. Local ignored logs are `market-build-verify.log`, `market-pos-session-test.log`, and `market-focused-test.log`; detailed JUnit XML/text is in `target/surefire-reports/`. The packaged artifact is `target/pos-0.0.1-SNAPSHOT.jar`.

Earlier opt-in POS integration attempts exposed two stale fixture imports (Notes public filter and receipt price-override policy); both were corrected in the test configuration, then all 29 tests passed and the final full build passed. A disposable `sheet` schema was prepared for that fixture's scanned JPA entities. No production configuration was altered for those tests.

The 380 skips are existing opt-in suites/fixtures whose environment was not configured: `APPLICATION_TEST_URL`, `CALENDAR_TEST_URL`, `CATALOG_TEST_URL`, `COSTING_TEST_URL`, `FACE_TEST_URL`, `FINANCE_TEST_URL`, `MINI_SHOP_TEST_URL`, `NOTES_TEST_URL`, `PURCHASE_TEST_URL`, `SHEET_TEST_URL`, `STOCK_TEST_URL`, `WAREHOUSE_ARCHIVE_TEST_URL`, plus `FACE_EVALUATION_MANIFEST`, `FACE_PARITY_FIXTURE`, and `FACE_REAL_MODELS_TEST`. They were not counted as passing. No Market test was skipped.

V81 was applied through Flyway to disposable historical-contract fixtures, preserving the existing product/user rows and enforcing tenant foreign keys. Prior single-shop Market migration is not applicable to the inspected checkout: no such module/tables/migrations exist. A production-backup upgrade rehearsal and real Next.js/Google integration were not performed.

## File manifest

Paths below are relative to the `spring_pos_api` repository root. Ignored local build/test logs and generated `target/` output are not source changes.

- `.env.example`
- `docker/docker-compose.yml`
- `docs/MARKET_CUSTOMER_API.md`
- `docs/MARKET_FRONTEND_INTEGRATION.md`
- `docs/MARKET_IMPLEMENTATION_REPORT.md`
- `docs/MARKET_MERCHANT_API.md`
- `docs/MARKET_MULTIVENDOR_SETUP.md`
- `src/main/java/com/binhlaig/pos/auth/jwt/JwtAuthFilter.java`
- `src/main/java/com/binhlaig/pos/config/SecurityConfig.java`
- `src/main/java/com/binhlaig/pos/market/catalog/dto/MarketPage.java`
- `src/main/java/com/binhlaig/pos/market/catalog/dto/MarketProductResponse.java`
- `src/main/java/com/binhlaig/pos/market/catalog/dto/MarketProductsResponse.java`
- `src/main/java/com/binhlaig/pos/market/catalog/MarketCatalogController.java`
- `src/main/java/com/binhlaig/pos/market/catalog/MarketCatalogRepository.java`
- `src/main/java/com/binhlaig/pos/market/catalog/MarketCatalogService.java`
- `src/main/java/com/binhlaig/pos/market/config/MarketSettings.java`
- `src/main/java/com/binhlaig/pos/market/customer/MarketCustomer.java`
- `src/main/java/com/binhlaig/pos/market/customer/MarketCustomerController.java`
- `src/main/java/com/binhlaig/pos/market/customer/MarketCustomerRepository.java`
- `src/main/java/com/binhlaig/pos/market/customer/MarketCustomerService.java`
- `src/main/java/com/binhlaig/pos/market/exception/MarketExceptionHandler.java`
- `src/main/java/com/binhlaig/pos/market/merchant/MarketMerchantController.java`
- `src/main/java/com/binhlaig/pos/market/merchant/MarketMerchantService.java`
- `src/main/java/com/binhlaig/pos/market/security/MarketIdentity.java`
- `src/main/java/com/binhlaig/pos/market/security/MarketSecurityConfig.java`
- `src/main/java/com/binhlaig/pos/market/security/MarketTokenVerifier.java`
- `src/main/java/com/binhlaig/pos/market/shop/dto/MarketPublicationRequest.java`
- `src/main/java/com/binhlaig/pos/market/shop/dto/MarketStoreRequest.java`
- `src/main/java/com/binhlaig/pos/market/shop/MarketShop.java`
- `src/main/java/com/binhlaig/pos/market/shop/MarketShopController.java`
- `src/main/java/com/binhlaig/pos/market/shop/MarketShopRepository.java`
- `src/main/java/com/binhlaig/pos/market/shop/MarketShopService.java`
- `src/main/resources/db/migration/V81__market_multivendor.sql`
- `src/test/java/com/binhlaig/pos/market/MarketPostgresTest.java`
- `src/test/java/com/binhlaig/pos/auth/session/SessionIntegrationTest.java`
- `src/test/java/com/binhlaig/pos/market/MarketSecurityTest.java`
- `src/test/java/com/binhlaig/pos/market/MarketTokenVerifierTest.java`
