# Factory Finance daily close

Factory owners only: the authenticated USER must belong to the shop, have ADMIN role and authority, and the shop must be FACTORY. Neither shop ID nor closing actor is accepted from the request. Dates use the shop timezone (Asia/Yangon or Asia/Tokyo); dates after the shop's current date return 400.

## API / Next.js Finance page

Use the existing authenticated API client. All monetary fields, including source amounts and the rate, are decimal strings. IDs of Orders and closes are UUIDs; source IDs are strings (Receiving IDs are bigint).

| Method | Path | Finance page action |
| --- | --- | --- |
| GET | `/api/factory/finance/daily/preview?date=2026-01-02` | Load selected day's preview |
| POST | `/api/factory/finance/daily/close` | Close using the exact preview token |
| GET | `/api/factory/finance/closes?page=0&size=50` | Closed days, newest first; size 1–100 |
| GET | `/api/factory/finance/closes/{id}` | Frozen totals/sources plus live late-source IDs |

Preview response example (source IDs abbreviated here):

```json
{
  "date": "2026-01-02",
  "timezone": "Asia/Yangon",
  "formula": "(income + expense) * rate",
  "rate": "0.15",
  "previewToken": "<64 lowercase hex characters returned by server>",
  "canClose": true,
  "emptyDay": false,
  "label": "နေ့စာရင်း",
  "totals": [
    {"currency":"MMK","income":"100000","expense":"60000","estimatedProfit":"24000"}
  ],
  "sources": [
    {"sourceType":"ORDER","sourceId":"<order UUID>","date":"2026-01-02","currency":"MMK","amount":"100000"},
    {"sourceType":"RECEIVING","sourceId":"1","date":"2026-01-02","currency":"MMK","amount":"60000"}
  ],
  "issues": []
}
```

POST close body:

```json
{"date":"2026-01-02","previewToken":"<copy the previewToken unchanged>"}
```

Successful close returns 200 and the detail object:

```json
{
  "id":"<close UUID>",
  "date":"2026-01-02",
  "periodType":"DAY",
  "timezone":"Asia/Yangon",
  "closedBy":7,
  "closedAt":"2026-01-03T00:00:00Z",
  "formula":"(income + expense) * rate",
  "rate":"0.15",
  "emptyDay":false,
  "label":"နေ့စာရင်း",
  "totals":[{"currency":"MMK","income":"100000","expense":"60000","estimatedProfit":"24000"}],
  "sources":[
    {"sourceType":"ORDER","sourceId":"<order UUID>","date":"2026-01-02","currency":"MMK","amount":"100000"},
    {"sourceType":"RECEIVING","sourceId":"1","date":"2026-01-02","currency":"MMK","amount":"60000"}
  ],
  "lateSources":[]
}
```

List returns `{ "content": [<detail metadata without totals/sources/lateSources>], "page": 0, "size": 50, "totalElements": 1 }`. Read detail for each day's totals.

An empty day has `emptyDay:true`, `label:"စာရင်းမရှိ"`, and empty totals/sources arrays; it can be closed normally.

Incomplete source example:

```json
{
  "canClose":false,
  "issues":[{"sourceType":"RECEIVING","sourceId":"1","reason":"Missing or invalid purchase cost per package"}]
}
```

The other preview fields are still present. Totals include only validated sources and are **partial whenever issues exist**. The page must display issues and disable close when `canClose` is false. Missing/invalid totals, currency, package count, bulk details and purchase cost are never silently valued at zero. Explicit zero monetary amounts are valid. Orders missing a usable date format are flagged in previews because they cannot be assigned to an accounting day.

409 bodies:

```json
{"code":"STALE_PREVIEW","details":{"message":"Reload daily preview"}}
```

Other codes: `INCOMPLETE_SOURCES` (details is the issue array), `DAY_ALREADY_CLOSED` (details contains the existing close ID). Preview issues can include `SOURCE_ALREADY_CLOSED` when a source was already captured by another close. On stale preview, fetch and display a fresh preview before another close attempt. On a network timeout, resend the **same date and token**: it returns the existing close without duplicate inserts. No additional Idempotency-Key header is needed. Cross-shop close IDs return 404.

## Accounting and persistence

Income reads each CONFIRMED, non-deleted factory Order's `document.total`, `document.currency`, and `document.deliveryDate`. Dispatch tables are never joined, so multiple dispatches cannot multiply income.

Expense reads CONFIRMED BULK Receivings on `received_date`, joining details on **both shop_id and receiving_id**. It uses `package_count × snapshot.bulk.purchaseCostPerPackage` through the existing `ReceivingBulkSupport` validation/calculation. Finished Receivings, raw stock, production consumption and POS sales are outside this calculation.

Each currency is accumulated independently with BigDecimal. Estimated profit is exactly `(income + expense) × 0.15`, without rounding or currency conversion.

V57 follows the checkout's existing V56. It adds immutable `factory_finance_closes`, `factory_finance_totals`, and `factory_finance_sources`. The close stores timezone, actor, time, formula/rate and preview token. Each source stores its ID/type and original accounting date, currency and amount. No foreign key to source tables is used, so source deletion cannot remove financial evidence.

Close reacquires the existing shop advisory transaction lock, rereads current eligible sources, recalculates, and compares a deterministic SHA-256 token bound to shop/date/timezone/formula/rate/source snapshots/issues. It uses the same lock as existing Factory source writes. Header, currency totals and source snapshots commit together. Unique `(shop_id,period_type,period_start)` and `(shop_id,source_type,source_id)` constraints prevent duplicate days and reused sources. Exact retries return the stored close even after subsequent source changes. The late-source list is live and may change; saved totals and saved sources remain frozen.

For future monthly aggregation, sum stored totals by currency and close period; do not reread live Orders/Receivings:

```sql
select t.currency, sum(t.income), sum(t.expense), sum(t.estimated_profit)
from factory_finance_closes c
join factory_finance_totals t on t.shop_id=c.shop_id and t.close_id=c.id
where c.shop_id=:authenticated_shop_id and c.period_type='DAY'
  and c.period_start>=:month_start and c.period_start<:next_month
group by t.currency;
```

## Late entries and follow-up

Detail's `lateSources` lists currently eligible Orders/Receivings for the closed day whose IDs were not included. New confirmations and backdated records are reported there and never added automatically. Source edits/deletions cannot change saved totals. Late entries remain outside any close until an explicit adjustment flow exists.

Follow-up: design an owner-authorized adjustment ledger linked to the original close/source, with reason, actor, immutable values, idempotency and explicit monthly roll-up rules. Frontend, adjustment posting, monthly close and yearly close are not implemented here.

## Verification

Run against a disposable PostgreSQL database named `costing_test`; tests create and drop their own schemas and apply the actual Factory Flyway migrations:

```powershell
$env:FINANCE_TEST_URL='jdbc:postgresql://localhost:55439/costing_test'
$env:FINANCE_TEST_PASSWORD='<test database password>'
.\mvnw.cmd test
```

`FinancePostgresTest` covers normal/empty closes, exact mixed currencies, incomplete amounts/currency/details, changed source IDs/values, concurrent close and retry, cross-shop/owner authorization, future dates, immutable snapshots/late sources, rollback, database uniqueness and HTTP decimal-string/409 contracts. Other PostgreSQL test groups retain their existing opt-in environment variables.

Verified on PostgreSQL 16.14: 14 Finance tests passed, no failures/errors/skips. Full `mvnw.cmd test`: 454 cases, 206 passed, 6 errors, 242 skipped. The six errors are existing `BusinessTypeAuthTest` parameterized cases: its two-argument `SessionService.refresh` mock does not match the three-argument call introduced by the checkout's pre-existing uncommitted AuthService changes. Those auth files were not changed by this implementation. Full Maven output is in `finance-maven-test-run.log` (ignored by Git); Surefire reports are under `target/surefire-reports`.
