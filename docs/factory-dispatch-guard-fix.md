# Factory Dispatch confirmation: V49 alias fix

At inspected HEAD 3e1015d, V48 is the latest migration and V49 is absent. V48's
factory_dispatch_guard declares the PL/pgSQL record variable `o factory_orders`
and also aliases factory_orders as `o` in its confirmation query. This makes
`o.shop_id` ambiguous (reported PostgreSQL SQLSTATE 42702). Spring reports the
outer prepared UPDATE from DispatchService.transition as bad SQL grammar, but
the defect is inside the database trigger, not the statement's parameters.

V49__fix_factory_dispatch_guard_alias.sql replaces the complete existing function
using CREATE OR REPLACE FUNCTION and changes only the confirmation query alias
from `o` to `fo`. All identity/snapshot checks, line consumption matching,
fulfillment revision checks/increments and terminal-state protections remain.
V48 and all earlier migrations/checksums are unchanged. No trigger is removed,
disabled or recreated; the existing trigger calls the replaced function.
DispatchService, stock/reservation functions and the API contract are unchanged.
Related Dispatch functions were inspected; no other record/table alias collision
was found. No speculative changes were made to them.

## Apply through normal startup (Windows PowerShell)

Keep the existing datasource URL, credentials and valid JWT secret configured.
Review pending migrations before deliberately starting the application against
your database. The implementation did not connect to or migrate that database.

```powershell
Set-Location 'C:\Users\Owner\Desktop\pos_project\backend_spring_boot\spring_pos_api'
$env:JPA_DDL_AUTO = 'none'
$env:SPRING_JPA_HIBERNATE_DDL_AUTO = 'none'
$env:SPRING_FLYWAY_ENABLED = 'true'
$env:SPRING_FLYWAY_VALIDATE_ON_MIGRATE = 'true'
.\mvnw.cmd spring-boot:run
```

Flyway should validate existing migrations and apply version 49, followed by
normal EntityManagerFactory/Tomcat startup. Do not run repair/clean or edit V48.
Remove any external Flyway target below 49, skip-executing-migrations override,
or custom migration location excluding the new file. Ensure you are running
the rebuilt application against the intended database/schema.

In a second shell, using the configured HTTP port:

```powershell
Invoke-RestMethod 'http://localhost:8080/actuator/health'
```

Health alone does not verify the trigger. The following read-only SQL can check
the migration and installed function in the actual application schema:

```sql
SELECT current_database(), current_schema();
SHOW search_path;
SELECT version, description, success
FROM flyway_schema_history WHERE version IN ('48','49') ORDER BY installed_rank;
SELECT pg_get_functiondef('factory_dispatch_guard()'::regprocedure);
```

The confirmation branch should use `FROM factory_orders fo WHERE fo.shop_id=...`.
If V49 is already successful but the old function remains, investigate the
database/schema/search_path and running build, and any later manual replacement;
do not create another duplicate migration blindly. If confirmation still fails,
capture the deepest PostgreSQL exception's SQLSTATE, message, DETAIL and CONTEXT.
A code other than 42702 requires investigation of that actual cause; this alias
change is not evidence that all possible Dispatch errors are fixed.

## Regression tests

Compile and run the database-independent suite without bootstrapping the
application against an unverified configured datasource:

```powershell
.\mvnw.cmd -DskipTests compile
.\mvnw.cmd '-Dtest=!PosApplicationTests' test
```

For an **existing disposable local** PostgreSQL database named costing_test only,
run the real Flyway/Spring transaction tests. Never set this URL to important data.
Fixtures use isolated random test schemas and clean only their own fixture data.

```powershell
$env:COSTING_TEST_URL = 'jdbc:postgresql://localhost:5432/costing_test'
$testPassword = Read-Host 'Disposable costing_test postgres password' -AsSecureString
$env:COSTING_TEST_PASSWORD = [System.Net.NetworkCredential]::new('', $testPassword).Password
.\mvnw.cmd '-Dtest=ProductionPostgresTest,DispatchMigrationPostgresTest,ReceivingMigrationPostgresTest,FactoryCheckoutMigrationPostgresTest,RawReceivingBatchMigrationPostgresTest,CostingPostgresTest' test
Remove-Item Env:COSTING_TEST_PASSWORD
Remove-Item Env:COSTING_TEST_URL
```

ProductionPostgresTest.dispatchV49GuardConfirmsOnceAndRollsBackRejectedConfirmation
executes an actual service confirmation, verifies exactly-once physical/reserved
deductions, consumption, fulfillment and stock revisions, retries the original
idempotency key, and tests confirmed edit/delete guards. It then inserts valid
consumption in a test transaction and makes the real confirmation UPDATE fail on
a deliberately stale fulfillment revision. The test requires SQLSTATE P0001 and
the existing "Stale fulfillment revision" guard message, and verifies that the
entire transaction (including balances, movements, revisions/events and draft
state) rolls back. No business trigger/guard is disabled.

DispatchMigrationPostgresTest upgrades V48 to V49, validates Flyway checksums,
and compares pg_get_functiondef before/after to prove that only the alias changed.
Its existing V47-to-V48 test remains explicitly targeted at V48. Other existing
upgrade tests now expect latest migration 49.

Observed checks for this fix on Java 21:
- Compilation passed.
- Regression run excluding PosApplicationTests: 344 discovered, 176 passed,
  168 opt-in database tests skipped, zero failures/errors.
- Whitespace checks passed.

No disposable PostgreSQL connection was configured; local PostgreSQL tools/service
were unavailable in this execution environment. Database tests, the reported
42702 reproduction and real application startup were **not verified here**.
Compilation/mocked tests do not establish that the trigger executes successfully.
No live data, frontend, Flyway history, push or deployment was changed. Docker
was not used.
