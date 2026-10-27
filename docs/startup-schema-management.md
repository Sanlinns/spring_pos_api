# Startup and schema ownership on Windows

Flyway owns application schema changes. The application default is now
`spring.jpa.hibernate.ddl-auto: ${JPA_DDL_AUTO:none}`. Flyway remains enabled and
its migration validation is unchanged. The Compose example also defaults to
`none`; `.env.example` explicitly sets `JPA_DDL_AUTO=none`. Docker is not needed
to run this application with locally installed PostgreSQL.

## Why this startup failed

With Hibernate `ddl-auto=update`, Hibernate compares JDBC database metadata with
entity mappings and attempts DDL when it detects a type/length difference.
`CostingSheet.status` is mapped as a string enum, `@Column(length=30)`, so the
reported ALTER targets `varchar(30)`. V36 already defines `status VARCHAR(30)`
with DRAFT/FINALIZED constraints. V47 creates `factory_packing_stock`, whose
current-price expression references that status column. PostgreSQL rejects the
type alteration while the view depends on it. Connection-closed,
entityManagerFactory and Tomcat failures follow the initial DDL failure.

The ALTER's target does **not** establish the actual deployed column type.
Earlier Hibernate update runs could have widened it (for example to varchar(255)
before the explicit mapping length), or a different schema/configuration could
be selected. Those are possibilities, not verified facts about this database.
The local `.env` inspected in this workspace has JPA_DDL_AUTO=validate, while
the current process has no schema-generation override. Spring Boot does not
automatically load a repository `.env` when invoked by Maven; an IDE, shell
loader or Compose can load it separately. `validate` does not issue this ALTER;
the failed process therefore needs its own effective configuration checked.

The entity already matches the migration-defined varchar(30) schema and was
left unchanged. No new migration is justified without evidence of a genuine
required schema change. Latest migration at inspection: V47. No applied
migration, view, table or data was changed by this fix.

## Configuration overrides to inspect

There are no profile-specific application configuration files checked into this
repository, and application.properties contains no schema-generation override.
Check your selected external profile/configuration and IntelliJ Run Configuration
as well as these environment properties:

- `JPA_DDL_AUTO`: used by this project's YAML placeholder. An existing `update`
  value still overrides the new default. Set it to `none` in the process and in
  whichever persistent user/machine/IDE/.env setting supplies it.
- `SPRING_JPA_HIBERNATE_DDL_AUTO`: directly overrides the Spring Boot property;
  set it to `none` as well when diagnosing stale settings.
- `SPRING_JPA_PROPERTIES_HIBERNATE_HBM2DDL_AUTO`, Java
  `-Dhibernate.hbm2ddl.auto`, and external `hibernate.hbm2ddl.auto` properties.
- `spring.jpa.properties.jakarta.persistence.schema-generation.database.action`
  (environment form
  `SPRING_JPA_PROPERTIES_JAKARTA_PERSISTENCE_SCHEMA_GENERATION_DATABASE_ACTION`).
  Standard JPA schema-generation actions must not enable create/drop either.
- Command-line `--spring.jpa.hibernate.ddl-auto=update`, JVM
  `-Dspring.jpa.hibernate.ddl-auto=update`, Maven run arguments, and IDE VM/program
  arguments; remove or change them.
- `SPRING_APPLICATION_JSON`, `SPRING_CONFIG_LOCATION`,
  `SPRING_CONFIG_ADDITIONAL_LOCATION`, `SPRING_PROFILES_ACTIVE`, and external
  application/profile files. Do not print credential-bearing configuration.

Tests explicitly using update/create-drop are isolated, opt-in disposable
fixtures, not runtime defaults. The stock-api.md create-drop example is test-only
and must not be reused to start the application against important data. No such
settings were changed or run against a live database here.

Inspect the persisted project override without exposing other environment values:

```powershell
[Environment]::GetEnvironmentVariable('JPA_DDL_AUTO', 'User')
[Environment]::GetEnvironmentVariable('JPA_DDL_AUTO', 'Machine')
```

To replace a user-level override for future processes, if that is where you
configured it:

```powershell
[Environment]::SetEnvironmentVariable('JPA_DDL_AUTO', 'none', 'User')
```

Restart IntelliJ/terminals after changing inherited user/machine variables.
Machine-level settings and IDE-specific overrides must be corrected at their
source. Changing the YAML fallback alone cannot override an explicit update.

## Read-only database inspection

Before running the updated application, inspect the existing database using your
normal PostgreSQL account (change executable path, role and database if needed):

```powershell
& 'C:\Program Files\PostgreSQL\16\bin\psql.exe' -X -W -h localhost -p 5432 -U posuser -d posdb
```

Run these statements in psql. They do not alter the database:

```sql
BEGIN READ ONLY;
SELECT current_database(), current_user, current_schema();
SHOW search_path;
SELECT table_schema, data_type, udt_name, character_maximum_length, is_nullable
FROM information_schema.columns
WHERE table_name='factory_costing_sheets' AND column_name='status'
ORDER BY table_schema;
SELECT n.nspname AS schema_name, c.relname,
       format_type(a.atttypid,a.atttypmod) AS actual_type
FROM pg_attribute a
JOIN pg_class c ON c.oid=a.attrelid
JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE c.relname='factory_costing_sheets' AND a.attname='status'
  AND a.attnum>0 AND NOT a.attisdropped;
SELECT schemaname, viewname, definition
FROM pg_views WHERE viewname='factory_packing_stock';
SELECT version, description, success
FROM flyway_schema_history ORDER BY installed_rank;
SELECT status, count(*) FROM factory_costing_sheets GROUP BY status;
SELECT id, status FROM factory_costing_sheets ORDER BY id LIMIT 5;
SELECT count(*) FROM factory_packing_stock;
COMMIT;
```

Use the actual application schema for the unqualified queries if search_path
does not match the application. A wider varchar containing only DRAFT/FINALIZED
does not by itself prevent enum reads, but is still schema drift to record.
Unexpected enum values, a non-string type, missing columns/view, or query errors
need investigation; `none` does not repair them. Flyway checksum validation
validates migration files/history, not every deployed column's current shape.
Do not drop/recreate the view or run clean/repair to bypass this failure.

## Run the updated backend

Use PowerShell with the existing, valid datasource credentials and Base64 JWT
signing key already configured. Keep the existing JWT key; do not rotate it as
part of this fix. If credentials are not configured, set the datasource URL,
username/password and APP_JWT_SECRET to your existing values before the command.

```powershell
Set-Location 'C:\Users\Owner\Desktop\pos_project\backend_spring_boot\spring_pos_api'
$env:JPA_DDL_AUTO = 'none'
$env:SPRING_JPA_HIBERNATE_DDL_AUTO = 'none'
$env:SPRING_JPA_PROPERTIES_HIBERNATE_HBM2DDL_AUTO = 'none'
$env:SPRING_JPA_PROPERTIES_JAKARTA_PERSISTENCE_SCHEMA_GENERATION_DATABASE_ACTION = 'none'
$env:SPRING_FLYWAY_ENABLED = 'true'
$env:SPRING_FLYWAY_VALIDATE_ON_MIGRATE = 'true'
.\mvnw.cmd spring-boot:run
```

If the shell does not have the local connection URL configured, use
`$env:SPRING_DATASOURCE_URL='jdbc:postgresql://localhost:5432/posdb'` with the
correct existing database name. The example `.env` uses host `db` for Compose;
that hostname is not the default local PostgreSQL hostname. Do not paste sample
passwords over real credentials. Normal startup can apply pending Flyway
migrations; inspect the migration history/pending changes before running against
important data. This fix does not automatically start or migrate that database.

Success requires Flyway validation/migration to finish, the EntityManagerFactory
to initialize, and logs showing Tomcat started and `Started PosApplication`.
There should be no Hibernate `alter table` statements. In a second shell:

```powershell
Invoke-RestMethod 'http://localhost:8080/actuator/health'
```

Expect status UP (use the configured SERVER_PORT if different). Then exercise
authenticated Costing and Packing product reads; health alone cannot prove the
entire deployed schema matches the application's queries.

## Verification performed for this fix

Inspected HEAD `94ada6ce564eef7be20dd5ce6ecf94f8bfc16b48` on main; no applicable
AGENTS.md was present in the repository or its ancestor directories.

- `mvnw.cmd -DskipTests compile`: passed on Java 21.
- `mvnw.cmd -Dtest=!PosApplicationTests test`: passed, 324 discovered tests,
  171 passed, 153 opt-in database tests skipped, zero failures/errors.
- `git diff --check`: passed.

PosApplicationTests was excluded because it starts the full application against
the configured datasource. No disposable local PostgreSQL test URL was provided,
and no local PostgreSQL tools/service were found in this execution environment.
Migration/startup verification against PostgreSQL 16 and the actual deployed
column type remain unverified. No connection to the important database, live
startup, Flyway clean/repair, schema modification or Docker operation was performed.
