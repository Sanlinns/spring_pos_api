# Shop timezone implementation audit

Inspected and implemented on 2026-10-06. Backend: `spring_pos_api`. Frontend: sibling repository `web_dashboard/pos-web-dashboard` (Next.js 15.5.24).

## Root cause and inspected database

Event timestamps were created with server-local `LocalDateTime.now()`, exposed without an offset, and parsed/formatted using the browser's timezone. Timecard `workDate`, monthly receipt counts, and subscription expiry checks used the server's calendar. The application did not have an authenticated per-shop timezone.

A read-only inspection of the running `pos_db` database confirmed:

| Tables | Existing event timestamp columns |
| --- | --- |
| `pos_receipts` | `timestamp without time zone` |
| `timecard_shifts`, `timecard_breaks` | `timestamp without time zone` |
| `tasks`, `receipt_settings`, `receipt_ads`, `shop_features`, `timecard_schedules` | `timestamp without time zone` |
| Restaurant orders/items/payments, kitchen tickets/items, restaurant tables | `timestamp with time zone` |
| Products/stock movements, shops, users, shop settings, subscriptions, administrator and authentication/session tables | `timestamp with time zone` |

The database session reported `Etc/UTC`. This does not prove the historical Java process timezone. Hibernate's existing `ddl-auto=update` also means Flyway definitions alone cannot establish the deployed schema. No production timestamp values were updated during inspection or testing.

PostgreSQL stores `timestamptz` as an absolute instant; its session timezone affects textual display. See [PostgreSQL date/time documentation](https://www.postgresql.org/docs/current/datatype-datetime.html). Java `Instant` represents an event on the timeline: [Java 21 Instant documentation](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/Instant.html).

## Migration and existing-data policy

Added `src/main/resources/db/migration/V32__shop_timezones_and_utc_events.sql`:

- Adds `shops.timezone VARCHAR(64) NOT NULL DEFAULT 'Asia/Yangon'`.
- Constrains timezone to `Asia/Yangon` or `Asia/Tokyo`.
- Adds 15 nullable `TIMESTAMPTZ` columns for the ambiguous event fields, with `_utc` suffixes.
- Does not alter any existing timestamp column type or backfill any historical event.

The migration was tested in a disposable database schema and rolled back after assertions. The initial application-context test also triggered Flyway against the default local `pos_db` before failing on missing JWT configuration. A final read-only check confirmed that the local database is now at V32 and contains `shops.timezone`. The migration is additive; no existing timestamp types or historical timestamp values were converted. Subsequent context/integration tests explicitly used an isolated disposable database. This task did not deploy the application to another environment.

For timezone-less tables, existing `LocalDateTime` fields remain compatibility columns. New saves populate authoritative `Instant` fields and UTC wall-clock compatibility mirrors. New API values come from the authoritative UTC field. Old values are returned in their original timezone-less form, without appending an invented `Z` or assigning a timezone.

The frontend labels these original wall-clock timestamps as `legacy local time`. Historical sales/calendar grouping retains their written calendar coordinates. Legacy timecard durations cannot safely be reconstructed from these values and show unavailable values until an audited backfill establishes their original timezone. A legacy open shift can still be closed; its newly recorded end timestamp is UTC.

Existing restaurant `timestamptz` values remain the same database instants. If historical writers originally recorded the wrong instant, changing the Java type cannot correct that history. Any historical correction requires independent evidence, a backup, and an explicit reviewed backfill.

## Timestamp types and all reviewed creation sites

| Module / site | Result |
| --- | --- |
| `PosReceipt` lifecycle and `PosReceiptService.create` | `createdAtUtc: Instant`; original `createdAt: LocalDateTime` retained for history/compatibility. API response/list values prefer UTC. |
| `PosReceiptItem` | No timestamp fields exist; no invented fields added. |
| `TimecardService.clockIn`, `clockOut`, `startBreak`, `endBreak`, automatic break close | `Instant.now()` for authoritative events. `workDate` comes from the same clock-in instant in the JWT-authenticated shop's timezone. |
| `TimecardShift`, `TimecardBreak` | UTC `Instant` fields added for clock-in/out and break start/end; original timezone-less columns retained. Lifecycle mirrors use explicit UTC. |
| `Task` creation/update | `createdAtUtc`, `updatedAtUtc: Instant`; legacy columns retained. |
| `ReceiptSetting`, `ReceiptAd` creation/update | `createdAtUtc`, `updatedAtUtc: Instant`; legacy columns retained. |
| `ShopFeature`, `TimecardSchedule` creation/update | `createdAtUtc`, `updatedAtUtc: Instant`; legacy columns retained. |
| `RestaurantOrder`, `RestaurantOrderItem`, `RestaurantPayment`, `RestaurantTable`, `KitchenTicket`, `KitchenTicketItem` | Existing `createdAt`/`updatedAt` changed from `LocalDateTime` to `Instant`, using existing `timestamptz` columns. Related DTOs and paidAt projections use `Instant`. |
| Receipt number, restaurant order number, kitchen ticket number generation | Explicit UTC formatter over `Instant.now()`. These strings are identifiers, not localized business timestamps. |
| `Product`, `StockMovement`, stock tracking, product deletion | Existing `Instant` fields and creation sites were already appropriate; retained. Database product `updated_at` is not mapped to a Java timestamp property. |
| `User`, `Staff` | No Java event timestamp fields exist. Users' database `created_at` is already `timestamptz`. Staff birthday/start-date remain `LocalDate`. |
| `Shop`, `AdminUser`, `SubscriptionPlan`, `ShopPlanOverride`, `ShopUsageMonthly`, `ShopSettings`, password reset tokens, login session store/service/cookies, owner/admin services | Existing offset-aware/JDBC contracts retained. Every active `OffsetDateTime.now()` creation now explicitly uses `ZoneOffset.UTC`. |
| `GlobalExceptionHandler` | Error timestamp creation explicitly UTC. |
| `MeService.currentUsage`, `PlanLimitService.refreshUsage/getOrCreateCurrentMonthUsage` | Current month uses the shop zone; local month boundaries convert to instants for new events. Legacy receipt count branch keeps written calendar boundaries without reinterpreting history. |
| Registration, administrator subscription changes, `PlanLimitService.isExpired`, `JwtAuthFilter` trial/expiry checks | Existing shops use their own calendar. New shops use the configured default shop zone because no shop timezone has yet been selected. |
| `JwtService` `new Date(...)`/`new Date()` | Epoch-based JWT issued-at/expiry values and comparisons are timezone-independent; retained. |
| `ZoneId.systemDefault()`, `TimeZone.getDefault()`, SQL `Timestamp`, `ZonedDateTime` | Reviewed by repository-wide searches. No active default-zone timestamp creation remains. JDBC `Timestamp` appears in an existing migration test, not business-event creation. |

All active Java source was searched for the requested types/creation methods. No active zero-argument `LocalDateTime.now()`, `LocalDate.now()`, `YearMonth.now()`, `ZoneId.systemDefault()`, or `TimeZone.getDefault()` remains. Commented-out prior implementations are inactive and were not treated as production code.

`LocalDateTime` remains intentionally in legacy compatibility mappings and local monthly query boundaries. `LocalDate` remains for work dates, schedule dates, subscription dates, staff birth dates, and staff start dates. Planned schedule start/end values remain `LocalTime` because they represent shop-local business clocks. Task `dueDate` remains the existing free-form local clock string; converting it would change its domain/API semantics.

## Authentication, frontend, and settings

`GET /api/me/shop` returns the shop timezone for both validated owner and staff principals using existing `AccountContextService`. `PUT /api/me/shop` preserves the existing owner/ADMIN permission requirement and validates the timezone with `ZoneId.of` plus the supported-values allowlist. Shop entity lifecycle validation and a database check also enforce the values. A frontend-supplied `shopId` is not used to choose or update a tenant.

The frontend provider reads `/api/me/shop` with the existing bearer/session infrastructure. Its in-memory timezone is keyed by authenticated credentials, resets on account changes, and ignores stale responses from earlier identities/generations. It does not alter JWT claims or persist a cross-account timezone cache.

`lib/date-time.ts` supplies shared date/time formatting, strict instant parsing, shop-local date keys, local-input conversion, and UTC calendar coordinates for charts. Chart coordinates are never persisted as instants. Date-only values are not shifted. UTC getters/setters keep calendar grouping independent of browser timezone and DST.

Settings now contains a timezone selector with **Myanmar (Asia/Yangon)** and **Japan (Asia/Tokyo)**. It saves only the IANA value through the authenticated owner endpoint. Timezone changes refresh subscribed pages/clocks without logging out.

Reviewed frontend sites include receipt history/detail/reprints, owner order history, dashboards and sales/product-sales analytics, all API timecard pages, planned schedule displays/inputs, task headers, device/session timestamps, POS refresh times, display/shop clocks, and the older local-only timecard components. Generic date-only calendar widgets and numeric/currency `toLocaleString` calls retain their own semantics. Restaurant table/kitchen/ordering placeholder pages currently do not display persisted event timestamps.

## Validation results

- Backend Maven tests: **108 passed, 0 failed, 15 skipped** across the normal suite and separately configured application-context test. The skipped tests are the pre-existing 12 stock integration tests and 3 stock migration tests requiring `STOCK_TEST_URL`.
- All **26 session/authentication integration tests** passed against an isolated PostgreSQL 16 `session_test` database, including a new owner timezone update, invalid timezone rejection, ignored foreign shop ID, staff timezone read, and denied staff update.
- New shop-time tests passed for Tokyo/Yangon midnight working dates, valid/invalid timezone values, UTC API serialization, and legacy-value preservation.
- New timecard service test passed for clock-in/out, break start/end, shop-local workDate, and tenant-scoped repository access.
- New transactional migration test passed under `America/Los_Angeles`, proving unchanged historical values/types, UTC column types, default timezone, and database validation.
- Receipt integration regression asserts a UTC `createdAt` ending in `Z` and a persisted non-null `createdAtUtc`.
- Backend `mvnw.cmd -DskipTests package`: **passed**.
- Frontend `tsc --noEmit --incremental false`: **passed**.
- Frontend timezone tests: **6 passed**, including same-instant display, midnight dates, legacy/date-only preservation, local inputs, stale account responses, and browser DST independence.
- All existing frontend test files plus timezone tests: **21 passed**, including currency/account-isolation and product-edit/stock regression tests.
- Frontend `npm run build`: **passed**, including type validation and generation of all 54 pages. Existing lockfile-root/Mongoose index warnings are nonblocking.

The initial default application-context run lacked a signing key. It subsequently passed with a test-only key and an explicitly disposable datasource; no real credentials were exposed or changed.

## API and display examples

Before, an absolute event could appear as `"createdAt": "2026-10-06T00:00:00"`, whose timezone was unspecified. Newly written events now appear as `"createdAt": "2026-10-06T00:00:00Z"`, alongside shop information such as `{"shopCode":"SHOP", "timezone":"Asia/Tokyo"}`. This example illustrates the contract change, not an automatic conversion of an old row.

The same `2026-10-06T00:00:00Z` displays as:

- Japan: **06/10/2026 09:00:00**.
- Myanmar: **06/10/2026 06:30:00**.

For `2026-10-05T16:30:00Z`, the Tokyo workDate is **2026-10-06** and the Yangon workDate is **2026-10-05**.

## Modified files for this task

Paths below are relative to their repository. Pre-existing unrelated work remains intact; this list includes only files receiving timezone-related edits/additions.

Backend Java paths are relative to `src/main/java/com/binhlaig/pos/`:

```text
admin/AdminAuthService.java
admin/AdminPlanController.java
admin/AdminShopService.java
admin/PlanLimitService.java
admin/Shop.java
admin/ShopUsageMonthly.java
admin/ShopUsageService.java
auth/AuthService.java
auth/PasswordResetService.java
auth/jwt/JwtAuthFilter.java
auth/session/SessionCookies.java
auth/session/SessionService.java
auth/session/SessionStore.java
common/GlobalExceptionHandler.java
common/ShopTime.java
me/MeService.java
me/dto/MyShopResponse.java
me/dto/UpdateMyShopRequest.java
owner/OwnerService.java
receipt/dto/ReceiptListResponse.java
receipt/dto/ReceiptResponse.java
receipt/entity/PosReceipt.java
receipt/repository/PosReceiptRepository.java
receipt/service/PosReceiptService.java
receiptsetting/entity/ReceiptAd.java
receiptsetting/entity/ReceiptSetting.java
restaurant/dto/KitchenTicketItemResponse.java
restaurant/dto/KitchenTicketResponse.java
restaurant/dto/RestaurantTableResponse.java
restaurant/entity/KitchenTicket.java
restaurant/entity/KitchenTicketItem.java
restaurant/entity/RestaurantTable.java
restaurant/order/RestaurantOpenOrderResponse.java
restaurant/order/RestaurantOpenOrderService.java
restaurant/payment/RestaurantOrder.java
restaurant/payment/RestaurantOrderItem.java
restaurant/payment/RestaurantPayment.java
restaurant/payment/RestaurantPaymentListResponse.java
restaurant/service/KitchenService.java
shop/ShopSettings.java
shopfeature/ShopFeature.java
shopfeature/dto/ShopFeatureResponse.java
task/entity/Task.java
timecard/entity/TimecardBreak.java
timecard/entity/TimecardShift.java
timecard/schedule/TimecardSchedule.java
timecard/service/TimecardService.java
```

Other backend paths:

```text
src/main/resources/application.yml
src/main/resources/db/migration/V32__shop_timezones_and_utc_events.sql
src/test/java/com/binhlaig/pos/common/ShopTimeTest.java
src/test/java/com/binhlaig/pos/common/TimezoneMigrationTest.java
src/test/java/com/binhlaig/pos/timecard/service/TimecardUtcTest.java
src/test/java/com/binhlaig/pos/auth/session/SessionIntegrationTest.java
src/test/java/com/binhlaig/pos/restaurant/order/RestaurantOpenOrderServiceTest.java
docs/SHOP_TIMEZONE_AUDIT.md
```

Frontend paths:

```text
lib/date-time.ts
lib/settings-api.ts
components/shop-timezone-provider.tsx
components/shop-timezone-settings.tsx
components/Providers.tsx
components/Setction/Time-clock.tsx
components/Setction/clock.tsx
components/dashboard/Tobar.tsx
components/header/NowText.tsx
components/header/TimeCard.tsx
components/header/header.tsx
components/schedule/fusion_schedule.tsx
app/admin/analytics/page.tsx
app/admin/orders/page.tsx
app/admin/page.tsx
app/admin/staff_time_card/page.tsx
app/admin/staff/page.tsx
app/admin/tasks/page.tsx
app/admin/time_card/page.tsx
app/dashboard/page.tsx
app/dashboard/receipts/page.tsx
app/dashboard/sale/page.tsx
app/dashboard/sales-analytics/page.tsx
app/dashboard/sales-by-product/page.tsx
app/dashboard/settings/page.tsx
app/dashboard/staff/page.tsx
app/dashboard/tasks/page.tsx
app/dashboard/timecard/page.tsx
app/display/page.tsx
app/timecard/page.tsx
app/timecard/schedule/page.tsx
tests/date-time.test.mjs
```
