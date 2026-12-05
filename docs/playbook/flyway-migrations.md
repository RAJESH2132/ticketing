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
