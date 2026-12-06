# Flyway Database Migrations

## 1. What and Why

- The database schema is created and changed only by versioned SQL files in
  `src/main/resources/db/migration`, named `V<number>__<description>.sql`.
- At startup Flyway compares the files with its history table, `flyway_schema_history`, and
  runs only the files that haven't run yet, in version order.
- For every applied file Flyway stores a checksum. An applied file is never edited; a fix is
  always a new file. Editing one makes Flyway refuse to start.
- Every schema change is reviewed in a pull request and runs identically on the laptop, in CI
  and in production, so environments can't drift apart.
- Hibernate never changes the schema (`ddl-auto: validate`); it only checks that the
  entities match the tables.

## 2. Minimal How

```
pom.xml (app):  spring-boot-starter-jdbc, spring-boot-starter-flyway, flyway-database-postgresql,
                org.postgresql:postgresql (runtime)
src/main/resources/db/migration/V1__baseline.sql   V<version>__<description>.sql, two underscores
application-local.yml   spring.datasource.url / username / password (values from .env)
application-test.yml    DataSourceAutoConfiguration + FlywayAutoConfiguration excluded
tests: Testcontainers postgres:18.7-alpine + @ServiceConnection
```
- No Java code: Spring Boot's `FlywayAutoConfiguration` sees Flyway + a `DataSource` and its
  `flywayInitializer` calls `flyway.migrate()` at startup, before anything uses the database.
- `migrate()` reads `classpath:db/migration`, compares with `flyway_schema_history`, validates
  checksums, and runs only new files in version order.
- First start: `Migrating schema "public" to version "1 - baseline"`. Every later start:
  `Schema "public" is up to date. No migration necessary.`

## 3. How It Breaks

- **Editing an applied migration** (even a comment): checksum mismatch, the app refuses to
  start (drill 1). Tests on a fresh Testcontainers database **don't** catch it.
- **Wrong file name or folder** (`V1_baseline.sql` with one underscore, or outside
  `db/migration`): Flyway silently finds nothing ("No migrations found").
- **Missing `flyway-database-postgresql`:** "Unsupported Database: PostgreSQL".
- **Two developers pick the same version number** on different branches: the second merge
  fails or applies out of order.
- **Hand-made changes on a database** (hotfix in prod): the schema drifts from the files; the
  next migration may fail only in that environment.
- **`ddl-auto: update`** next to Flyway: Hibernate changes the schema behind Flyway's back.

## 4. How To Handle

- Never edit an applied migration; fix forward with a new `V<n>`. Enforced in code review.
- An integration test applies all migrations to a real Postgres (same version as production)
  on every build.
- Schema changes only through migrations; Hibernate set to `ddl-auto: validate` (Phase 1).
- `repair` only after a human has checked the database really matches the files.
- Breaking changes (rename, drop) use expand-and-contract across two releases (Phase 5).

## 5. How To Check

### 5a. Evidence (2026-12-05)

- Red first: `FlywayMigrationIntegrationTest` → `Expecting actual: []` ("No migrations found");
  `TicketingApplicationTest` → `Failed to determine a suitable driver class` (the `test` profile
  had no database). Fixed with `V1__baseline.sql` and `application-test.yml` excluding the
  DataSource and Flyway auto-configuration.
- Green: `./mvnw verify` → `Tests run: 14, Failures: 0`, BUILD SUCCESS. Testcontainers
  (`postgres:18.7-alpine`): `Successfully applied 1 migration to schema "public", now at version v1`.
- Acceptance, app under `local` against the Compose Postgres
  (`java -jar ... --spring.profiles.active=local`), first run:
  ```
  The following 5 profiles are active: "local", "mock-oidc", "mock-payment", "mailpit", "redis-ratelimit"
  HikariPool-1 - Start completed.
  Database: jdbc:postgresql://localhost:5432/ticketing (PostgreSQL 18.7)
  Schema history table "public"."flyway_schema_history" does not exist yet
  Current version of schema "public": << Empty Schema >>
  Migrating schema "public" to version "1 - baseline"
  Successfully applied 1 migration to schema "public", now at version v1
  Started TicketingApplication in 2.108 seconds
  ```
  Second run:
  ```
  Successfully validated 1 migration
  Current version of schema "public": 1
  Schema "public" is up to date. No migration necessary.
  ```
  Flyway runs each migration **once**; on every later start it only **validates** the
  checksums and applies nothing.

### 5b. Break-it drills (run by the learner)

1. **Edit an applied migration** (learner, 2026-12-05): changed a comment in `V1__baseline.sql`
   after it had run on the local database, rebuilt, started under `local`.
   ```
   Validate failed: Migrations have failed validation
   Migration checksum mismatch for migration version 1
   -> Applied to database : -768497644
   -> Resolved locally    : -47076411
   Either revert the changes to the migration, or run repair to update the schema history.
   Application run failed
   ```
   - **Comments count:** the checksum covers the file's content, not just the SQL statements.
   - The app **refused to start**, before any request: the database no longer provably matches
     the files, so Flyway stops instead of guessing.
   - **`repair`** would overwrite the stored checksum with the new one. It's for fixing the
     history *after a human has checked* the database really matches, never a reflex.
   - **The tests would not have caught this:** Testcontainers starts an **empty** database every
     run, where V1 is applied fresh and its checksum always matches. The mismatch only appears on
     databases that already ran the old file: your laptop, staging, production. Protection is
     the rule "never edit an applied migration", enforced in code review.

## 6. Trade-offs

- **Flyway vs Hibernate `ddl-auto`:** explicit, reviewed SQL and identical results everywhere,
  at the cost of writing SQL by hand. `ddl-auto` is only acceptable for throwaway prototypes.
- **Flyway vs Liquibase:** Flyway is plain SQL and simpler; Liquibase supports XML/YAML
  changelogs, rollbacks and multiple databases, with more ceremony.
- **Migrate at app startup vs a separate step:** simplest for one instance; with many instances
  they compete for a lock and a slow migration delays startup. Larger systems run migrations as
  a deploy step before the new version starts.
- **Testcontainers vs H2 for tests:** real Postgres behaviour (types, indexes, locking) at the
  cost of needing Docker and a few seconds per run.

## 7. Interview Line

**30 seconds:** "Schema changes are versioned SQL files applied by Flyway at startup, in order,
exactly once, with checksums. They're reviewed like code and identical on every environment, and
an integration test runs all migrations against a real Postgres in Testcontainers."

**3 minutes:** add (1) how auto-configuration wires Flyway with no code; (2) the checksum drill:
editing even a comment stops startup, and fresh-database tests can't catch it, so the rule lives
in code review; (3) why not `ddl-auto: update`; (4) the `test` profile excludes the database so
fast tests need no Docker; (5) expand-and-contract for zero-downtime renames.
