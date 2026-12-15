# MINI_SHOP business type

MINI_SHOP is an independent business type for Binhlaig Mini Shop. SUPERMARKET, RESTAURANT, FASHION, FRUIT, BOTH and FACTORY remain supported. Registration and User defaults remain SUPERMARKET. No existing shop/account is converted by the migration or by application startup.

## Repository and implementation

Inspected local main at 969b9eae0640c316f30425a446e8de0377f6a66a. The existing uncommitted pyi/CUP implementation, including V73, was preserved. V73 was the latest migration present, so this change adds V74__add_mini_shop_business_type.sql.

BusinessType enum parsing already drives AuthController registration and AdminShopService registration/type editing. These existing flows now accept MINI_SHOP through the added enum value; no competing endpoint or new default was introduced. AuthController and JwtService were inspected and did not need code changes. Public login remains shared across all seven types. Existing authentication, origin/cookie rules, JWT claims, password validation, subscription checks and refresh semantics remain.

AuthService registration stores the same type in shops and its owner user in one transaction. AdminShopService.changeBusinessType already updates the selected shop and all associated users transactionally. Staff records have no independent business-type column: staff login and refresh derive it from the shop's associated user. Owner and staff token refresh rebuild responses/JWT claims from current persisted user state.

Products, Product Categories/Masters, POS checkout, receipts/sales, inventory, stock-in, staff, dashboard and reports retain their existing shop/owner/role/feature/plan gates. MINI_SHOP does not bypass disabled features or subscription quotas. For example, STAFF remains available only when its existing feature is enabled; its default is not automatically changed. PurchaseService already included MINI_SHOP in its retail shop-type allowlist and required no new change for this task.

Retail price overrides now recognize MINI_SHOP as eligible alongside the existing retail types; the existing shop switch and account grant/revocation rules still apply. This is not an unconditional permission grant.

Factory services continue to require exactly FACTORY. MINI_SHOP is explicitly denied restaurant POS/orders/tables/kitchen even if legacy shop flags or a subscription plan enable them. Auth, current-plan and shop-feature responses report these restaurant capabilities as false. Other types retain their prior restaurant flag behavior; this change does not rewrite their settings.

## Migration

V8 introduced users.business_type as NOT NULL varchar(30), default SUPERMARKET, with users_business_type_check. V13 and V35 expanded that check; V35 allowed the six existing types. V15 created shops.business_type as NOT NULL varchar(50), with no business-type CHECK. Later migrations do not add a shops business-type allowlist.

V74 replaces only users_business_type_check with the seven-value allowlist. shops already accepts MINI_SHOP, so no shops schema change or additional restriction is needed. Existing rows, defaults, NOT NULL, keys and other checks remain. No previous migration is edited. No UPDATE, DELETE or DROP TABLE is used by the migration.

For a local database copy, verify its JDBC URL, take a backup, and start the application with its existing Flyway configuration. V74 follows V73 transactionally. Do not use tests or migration verification against production.

## Authentication and account API

POST /api/auth/login remains the shared endpoint. Existing X-Device-ID and X-Device-Name headers, password checks, shopCode validation and cookie/origin requirements still apply. Example request:

```json
{"username":"admin","password":"<password>","shopCode":"SHOP001"}
```

A MINI_SHOP owner receives the existing AuthResponse, including:

```json
{"shopId":1,"shopCode":"SHOP001","username":"admin","businessType":"MINI_SHOP","token":"<JWT>","tokenType":"Bearer"}
```

The complete response still includes role, region, image, subscription, feature and limit fields. MINI_SHOP is also retained in staff-login responses/JWTs and both existing refresh routes. Clients should route by returned businessType rather than require a MINI_SHOP-only shared login endpoint.

Registration uses existing multipart fields on POST /api/auth/register, with businessType=MINI_SHOP. Omitted/blank businessType remains SUPERMARKET. This route retains its existing SUPER_ADMIN authorization. The existing protected POST /api/admin/shops/register also accepts businessType=MINI_SHOP. Existing PATCH /api/admin/shops/{shopId}/business-type accepts {"businessType":"MINI_SHOP"} under SUPER_ADMIN authorization, synchronizing shop and users. Ordinary owners/staff do not gain account-type editing permission.

## Read-only SQL verification

Run against the intended local/restored database:

```sql
SELECT business_type, count(*) AS shops FROM shops GROUP BY business_type ORDER BY business_type;
SELECT business_type, count(*) AS users FROM users GROUP BY business_type ORDER BY business_type;

SELECT s.id, s.shop_code, s.business_type AS shop_type,
       u.id AS user_id, u.business_type AS user_type
FROM shops s JOIN users u ON u.shop_id=s.id
WHERE u.business_type IS DISTINCT FROM s.business_type
ORDER BY s.id,u.id;

SELECT c.conrelid::regclass AS table_name,c.conname,pg_get_constraintdef(c.oid)
FROM pg_constraint c
WHERE c.conrelid IN ('shops'::regclass,'users'::regclass) AND c.contype='c'
ORDER BY table_name,c.conname;

SELECT table_name,column_name,data_type,is_nullable,column_default
FROM information_schema.columns
WHERE table_schema=current_schema() AND table_name IN ('shops','users') AND column_name='business_type';

SELECT version,description,success FROM flyway_schema_history
WHERE version IN ('73','74') ORDER BY installed_rank;
```

## Optional conversion of one existing shop

scripts/convert-one-shop-to-mini-shop.sql is a separate **psql** script, outside Flyway. It is never loaded by the application. It requires an explicitly verified, case-sensitive shop_code and a successful V74 migration. It refuses an absent shop, a non-SUPERMARKET target, no associated users, or inconsistent associated user type/code data.

First verify the target and associated users using a read-only query (substitute the actual verified code):

```sql
SELECT s.id,s.shop_code,s.business_type,u.id AS user_id,u.shop_code AS user_shop_code,u.business_type AS user_type
FROM shops s LEFT JOIN users u ON u.shop_id=s.id
WHERE s.shop_code='SHOP001' ORDER BY u.id;
```

Rehearse on a local copy; by default the script prints the proposed result and rolls everything back:

```text
psql --dbname="<local database connection>" -v "shop_code=SHOP001" -f scripts/convert-one-shop-to-mini-shop.sql
```

After verifying the code and rehearsal output, explicit application is:

```text
psql --dbname="<local database connection>" -v "shop_code=SHOP001" -v apply=true -f scripts/convert-one-shop-to-mini-shop.sql
```

The script takes the shop advisory lock and transaction-scoped table locks to block concurrent account creation/type edits during validation. It atomically updates one shop and all users with its shop_id, checks affected counts, and preserves unrelated shops. Lock acquisition times out after ten seconds. ON_ERROR_STOP and transaction rollback protect against partial updates. The only DROP used in tests removes synthetic fixture schemas, never application data.

Refresh or sign in again after a committed conversion because already-issued JWT claims are immutable. Staff IDs, shop IDs/codes, subscriptions, stock, receipts, products and permissions are not rewritten. If a committed change must be reversed, verify the same shop ID/code and use the existing protected admin business-type edit with SUPERMARKET, which synchronizes both shop and users transactionally.

## Files for this task

Created:

- src/main/resources/db/migration/V74__add_mini_shop_business_type.sql
- scripts/convert-one-shop-to-mini-shop.sql
- src/test/java/com/binhlaig/pos/auth/MiniShopAuthTest.java
- src/test/java/com/binhlaig/pos/auth/MiniShopMigrationTest.java
- src/test/java/com/binhlaig/pos/admin/MiniShopFeaturesTest.java
- docs/mini-shop-business-type.md

Modified:

- src/main/java/com/binhlaig/pos/user/BusinessType.java
- src/main/java/com/binhlaig/pos/auth/AuthService.java
- src/main/java/com/binhlaig/pos/me/MeService.java
- src/main/java/com/binhlaig/pos/admin/PlanLimitService.java
- src/main/java/com/binhlaig/pos/shopfeature/ShopFeatureService.java
- src/main/java/com/binhlaig/pos/receipt/service/PosPriceOverridePolicy.java

Earlier rice-unit source changes remain uncommitted and are separate from this list.

## Verification

Executed on Java 21 and isolated PostgreSQL 16.14:

- .\mvnw.cmd clean test: **831 tests, 0 failures, 0 errors, 265 skipped; 566 executed successfully**, duration 1:03.
- New suites: MiniShopAuthTest 10 passes; MiniShopFeaturesTest 11 passes; MiniShopMigrationTest 1 pass. Existing enum-parameterized authentication/admin tests also exercise MINI_SHOP automatically, while retaining regression cases for every old type.
- Flyway validated 74 migrations and applied V74 from a representative baseline-73 fixture. Existing six-type shop/user rows remained identical, new MINI_SHOP rows were accepted, SUPERMARKET remained the user default, and unknown values/unrelated CHECK/FK violations remained rejected.
- The migration test executes the actual conversion DO block against synthetic rows, checks selected users only, verifies rollback, and rejects missing codes and inconsistent associated accounts. Separately, actual psql runs verified default ROLLBACK, explicit COMMIT affecting only one selected synthetic shop/two users, and missing-code rejection (exit 3). The temporary fixture schema was removed afterward.
- .\mvnw.cmd -DskipTests package: **BUILD SUCCESS**.
- git diff --check: exit 0. Git emits only its existing Windows LF/CRLF normalization notices.
- Test database variables: MINI_SHOP_TEST_URL=jdbc:postgresql://localhost:55473/mini_shop_test; STOCK_TEST_URL, PURCHASE_TEST_URL and CATALOG_TEST_URL used their guarded disposable databases on the same local container. No .env credentials or production connection were used.

Remaining verification limits: 265 opt-in tests are skipped because their extra environment/database settings were not enabled, including the broader factory/session/sheet suites. The prior rice-task report documents existing factory fixture bootstrap errors; this task does not change those unrelated fixtures or claim they now pass. No compilation/test failures remain in the executed suites. Logs are retained under target/verification/mini-shop-test.log and mini-shop-package.log; individual JUnit reports remain in target/surefire-reports. Generated artifacts are ignored and can be removed by a later clean build.

The disposable PostgreSQL container is stopped after verification and retained locally. Source changes remain uncommitted. No deployment or git push was performed.
