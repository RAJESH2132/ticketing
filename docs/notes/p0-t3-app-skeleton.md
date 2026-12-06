# P0-T3 Application skeleton: questions and answers

Every question asked during P0-T3, with the answer. Newest at the bottom.

## Q1. Check question: with `--spring.profiles.active=local`, where do settings come from?

**Learner's answer:** "both; local overrides." ✔ Correct.

- Spring loads `application.yml` first (the defaults for every environment), then
  `application-local.yml` on top. For the same key, **the profile-specific file wins**.
- The full picture is a **priority list** of property sources. Higher beats lower:
  ```
  command-line args   --ticketing.booking.hold-ttl=5m       (highest)
  environment vars    TICKETING_BOOKING_HOLDTTL=5m
  application-local.yml
  application.yml                                            (lowest of these)
  ```
- That's why secrets and per-server values come from **environment variables**: they override
  the YAML without changing the jar (SPEC 4.4 rule 2).
- **Relaxed binding:** `ticketing.booking.hold-ttl`, `TICKETING_BOOKING_HOLDTTL` and
  `ticketing.booking.holdTtl` all map to the same setting.

## Q2. Check question: why fail at startup instead of a `null` later?

**Learner's answer:** "startup fails early before users hit it." ✔ Correct.

Extra detail for an interview:
- A `null` only explodes on the **code path that uses it**, maybe a rare one (refunds, expiry
  jobs), days or weeks after the deploy. By then nobody connects it to the config change.
- Failing at startup means the **deploy fails**. With rolling deploys and readiness checks, the
  new version never receives traffic, and the old version keeps serving. The error message
  names the exact property.
- **Interview line:** "Configuration errors should be deployment errors, not runtime errors."

## Q3. What is the `internal` folder, and why do we use it?

A **module** is one business area of the app: `booking`, `payments`, `events`... Each module is
one top-level package under `com.ticketing`, split in two:

```
com.ticketing.booking               ← PUBLIC API: what other modules may use
                                      (a facade interface, DTO records, domain events)
com.ticketing.booking.internal      ← PRIVATE: how booking works inside
                                      (BookingProperties, repositories, entities, services)
```

**Why:**
- Other modules depend only on the small public part. Booking can then change its internals
  (rename a table, rewrite a service) without breaking `payments` or `events`.
- In Phase 4 a module gets extracted into its own microservice. That only works if nobody else
  reaches into its internals. The public API becomes the HTTP or event contract.

**Why a folder name and not Java's `private`:** Java packages are flat. `booking` and
`booking.internal` are unrelated packages to the compiler, so classes in `internal` must be
`public` to be used by the rest of booking, and then *any* package could import them. Java can't
say "public, but only inside my module" (notes p0-t1 Q19). So `internal` is a **naming
convention**, and our ArchUnit test `ModuleBoundaryTest` **enforces** it on every build (Drill 1
in P0-T1 proved it).

**Why `BookingProperties` is in `booking.internal`:** only booking code will ever read the hold
TTL or the seat limit. No other module should depend on booking's settings. If one does, the
build fails.

## Q4. `BookingProperties`: did we only add "method parameters"? Is that the whole file?

Yes, that's the whole file, and those aren't method parameters. It's a **record** (Java 16+).

```java
public record BookingProperties(
    @NotNull Duration holdTtl,
    @Min(1) @Max(10) int maxSeatsPerBooking,
    @NotNull Duration expiryScanInterval) {}
```

The part in brackets is the record's **components**: the list of its fields. From that one
line, the **compiler generates** everything a classic class would need:

| You write | The compiler generates |
| --- | --- |
| `Duration holdTtl` | a `private final Duration holdTtl` field |
| all three components | a constructor `BookingProperties(Duration, int, Duration)` |
| | accessor methods `holdTtl()`, `maxSeatsPerBooking()`, `expiryScanInterval()` (no `get` prefix) |
| | `equals()`, `hashCode()` and `toString()` based on all fields |

The old-style equivalent would be about 40 lines: three fields, a constructor, three getters,
equals, hashCode and toString. The `{}` at the end is the (empty) body; you *can* add methods or
validation in it, but we don't need any.

**Records are immutable:** all fields are `final`, and there are no setters. That's ideal for
configuration: once Spring has bound and validated the values at startup, nothing can change
them later by accident.

**How Spring fills it:** Spring calls the generated constructor ("constructor binding") with the
values from YAML, converting `"10m"` into `Duration.ofMinutes(10)`, then `@Validated` runs the
`@NotNull`, `@Min` and `@Max` checks. The test reads them with `booking.holdTtl()`, the
generated accessor.

**Interview line:** "I use records for configuration properties: immutable, no boilerplate,
constructor-bound by Spring and validated at startup."

## Q5. Why do we need `BookingProperties` at all?

**Short answer:** it's the one place where the booking rules' *numbers* live, typed and checked,
so business code never hard-codes them and a wrong value can't reach production.

**What the three settings will control (Phase 1, booking):**
| Setting | Used for |
| --- | --- |
| `hold-ttl: 10m` | When you pick seats, they're *held* for you for 10 minutes while you pay. After that they're released for others. |
| `max-seats-per-booking: 6` | One booking can't grab more than 6 seats (stops one user or bot from buying a whole show). |
| `expiry-scan-interval: 15s` | A background job runs every 15 seconds to release holds that have expired. |

**Without this file, the alternatives are worse:**
1. **Hard-coded numbers** (`Duration.ofMinutes(10)` inside the service): changing them means
   changing code and redeploying; tests can't use a shorter hold; and Checkstyle's `MagicNumber`
   rule rejects them anyway (SPEC 0.6: "no magic numbers").
2. **`@Value("${ticketing.booking.hold-ttl}")` in each class:** the key is a string repeated in
   many places, a typo fails only when that class loads, there's no validation (`max-seats: 500`
   is accepted), and you can't see all booking settings in one place.

**With the record:** the booking service later simply asks for it in its constructor
(`BookingService(BookingProperties props)`) and calls `props.holdTtl()`. Tests pass in different
values (a 1-second hold to test expiry quickly), and every environment can override a value from
YAML or an environment variable, without touching code.

**Honest note:** today *only tests* read it, because the booking feature itself is Phase 1. We
added `booking` now because SPEC P0-T3 asks for the typed `ticketing.*` setup in the skeleton,
and booking is the first feature that needs it. The other blocks (security, cache, payment...)
arrive together with the features that read them.

## Q6. "The file is not updated": editor tab vs file on disk, and `AM` in `git status`

**What happened:** I changed `BookingProperties.java` on disk while it was open in Cursor. The
editor tab still showed the old text. Maven and git read the **disk**, not the editor.

- A tab with a **dot (●)** has unsaved changes. Saving it would write the old text **over** the
  newer file on disk. Close it with **Don't Save** and reopen to get the current version.
- The reverse also happens: you edit, forget **Ctrl+S**, and Maven runs the old code. Check: if
  the **test count** doesn't change after adding a test, the new test didn't run.

**`AM` in `git status --short`:** two columns, staging area then working folder.
| Code | Meaning |
| --- | --- |
| `A ` | new file, staged |
| `M ` | modified, staged |
| `AM` | added to staging, then **modified again** afterwards. The later change is NOT staged yet |
| `??` | untracked: git doesn't know the file |

Git commits only what's **staged**, so run `git add -A` again right before `git commit`.

## Q7. Step 3a: every new thing we added, file by file, explained

Legend: **[MUST]** = say it in an interview · **[UNDERSTAND]** = explain if asked ·
**[PLUMBING]** = know it exists.

### 1. `pom.xml`: `spring-boot-starter-validation` [MUST]

```xml
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-validation</artifactId>
</dependency>
```
- Brings **Jakarta Bean Validation** (the standard: `@NotNull`, `@Min`, `@Max`...) and
  **Hibernate Validator**, the engine that actually runs those checks.
- No version: the Spring Boot BOM supplies it (ADR-001).
- **Without it**, the annotations still compile, but nothing checks them: a silent gap.

### 2. `BookingProperties.java`: the settings record [MUST]

```java
@ConfigurationProperties("ticketing.booking")
@Validated
public record BookingProperties(
    @NotNull @DurationMin(minutes = 1) Duration holdTtl,
    @Min(1) @Max(10) int maxSeatsPerBooking,
    @NotNull Duration expiryScanInterval) {}
```
| Piece | What it does |
| --- | --- |
| `record` | Immutable data class; Java generates fields, constructor, accessors (Q4) |
| `@ConfigurationProperties("ticketing.booking")` | "Fill me from the settings that start with `ticketing.booking`" |
| `@Validated` | "Check my annotations when you create me", i.e. at startup |
| `@NotNull` | The value must be present (for objects like `Duration`) |
| `@Min(1) @Max(10)` | Number range. `int` can't be null; a missing int becomes 0, which `@Min(1)` rejects |
| `@DurationMin(minutes = 1)` | From Hibernate Validator: the duration must be at least 1 minute |
| `Duration` | A real time type. Spring converts `"10m"`, `"15s"`, `"2h"`; a bare number means **milliseconds** |

**How the values get in ("binding"):** Spring reads the settings, converts each text value to the
component's type (`"10m"` → `Duration.ofMinutes(10)`), matches names by **relaxed binding**
(`hold-ttl` = `holdTtl` = `HOLDTTL` in env vars), calls the record's constructor, then validates.
If any step fails, the app doesn't start, and the error names the property.

### 3. `TicketingApplication.java`: `@ConfigurationPropertiesScan` [MUST]

```java
@SpringBootApplication
@ConfigurationPropertiesScan
public class TicketingApplication { ... }
```
- Tells Spring: "find every `@ConfigurationProperties` class in this package and below, and
  register it as a bean". Like `@ComponentScan`, it starts at `com.ticketing` and goes down.
- **Without it**, `BookingProperties` is just a class nobody creates, so nothing can inject it.
  `TicketingApplicationTest` would fail with "no bean of type BookingProperties".
- Each future settings record (security, cache...) is found automatically; nothing to register.

### 4. `application.yml`: the first settings file [MUST]

```yaml
spring:
  application:
    name: ticketing
  profiles:
    group:
      local:  [mock-oidc, mock-payment, mailpit, redis-ratelimit]
      docker: [mock-oidc, mock-payment, mailpit, redis-ratelimit, observability]
      perf:   [mock-payment, redis-ratelimit, virtual-threads]
      prod:   [real-oidc, redis-ratelimit, observability]

ticketing:
  booking:
    hold-ttl: 10m
    max-seats-per-booking: 6
    expiry-scan-interval: 15s
```
- **Location** `src/main/resources/`: Maven copies it into the jar, and Spring Boot loads
  `application.yml` from the classpath automatically.
- **`spring.application.name`:** the app's name. It appears in logs (`[ticketing]`), and later in
  metrics and tracing.
- **`spring.profiles.group`:** activating the left side also activates everything in the list.
  `--spring.profiles.active=local` really means `local + mock-oidc + mock-payment + mailpit +
  redis-ratelimit`. Each **feature** profile will later switch one thing on, for example
  `mock-oidc` = log in through mock-oauth2-server. The environment profile just picks the set.
- **`ticketing.booking.*`:** our own settings, read by `BookingProperties`. These are the
  defaults for every environment; `application-<profile>.yml` or environment variables can
  override them.
- **YAML gotchas:** indentation is meaning (2 spaces, never tabs); inside `{ ... }` or `[ ... ]`
  a `${...}` must be quoted (the parse error we hit).

### 5. `BookingPropertiesTest`: testing the record alone [UNDERSTAND]

```java
private final ApplicationContextRunner runner =
    new ApplicationContextRunner().withUserConfiguration(EnableBookingProperties.class);

@EnableConfigurationProperties(BookingProperties.class)
static class EnableBookingProperties {}
```
- **`ApplicationContextRunner`** starts a **tiny Spring context** with only what you give it:
  no web server, no database, no YAML file. Each run takes milliseconds.
- **`@EnableConfigurationProperties(BookingProperties.class)`** registers just this one record,
  the test-sized version of `@ConfigurationPropertiesScan`.
- **`.withPropertyValues("ticketing.booking.hold-ttl=10m", ...)`** stands in for the YAML, so
  each test controls its own values.
- **`.run(context -> { ... })`** starts the context and hands it to your assertions:
  - `assertThat(context).hasNotFailed()` / `.hasFailed()`: did startup succeed?
  - `context.getBean(BookingProperties.class)`: get the filled-in record.
  - `context.getStartupFailure()`: the exception that stopped startup;
    `.hasStackTraceContaining("holdTtl")` checks it names the right property.
- The 4 tests: valid values bind; missing `holdTtl` fails; 50 seats fails; `hold-ttl=10` (10 ms)
  fails. One test, one reason: only **one** value is wrong in each failure test.

**Interview line:** "I test configuration classes with ApplicationContextRunner: fast, isolated,
and I can prove both that valid values bind and that invalid ones stop startup."

### 6. `ProfileGroupsTest`: testing the profile groups [UNDERSTAND]

```java
@Configuration(proxyBeanMethods = false)
static class NoBeans {}

new SpringApplicationBuilder(NoBeans.class)
    .web(WebApplicationType.NONE)
    .profiles("local")
    .run()
```
- **`SpringApplicationBuilder`** runs a real Spring Boot startup, so it **does** read
  `application.yml` and expands profile groups (ApplicationContextRunner doesn't).
- **`NoBeans`** is an empty configuration: no `@SpringBootApplication`, so no auto-configuration
  and none of our beans. We only want the *settings* part of startup. It stays fast, and won't
  need a database even after 3b adds one.
- **`.web(WebApplicationType.NONE)`**: don't start a web server.
- **`try (... context = ...run())`**: try-with-resources closes the context afterwards.
- `context.getEnvironment().getActiveProfiles()` returns the expanded list, e.g. `local`,
  `mock-oidc`, `mock-payment`, `mailpit`, `redis-ratelimit`.
- The `prod` test also checks `.doesNotContain("mock-oidc", "mock-payment")`: production must
  never accidentally use a fake login or fake payment.

### 7. `TicketingApplicationTest`: the real app starts [MUST]

```java
@SpringBootTest
@ActiveProfiles("test")
class TicketingApplicationTest {
  @Autowired BookingProperties booking;
  ...
}
```
- **`@SpringBootTest`** starts the **whole real application**: finds `TicketingApplication`,
  runs auto-configuration and our scans, and loads `application.yml`. It's the slowest kind of
  test, so we keep few of them.
- **`@ActiveProfiles("test")`**: run with the `test` profile (SPEC 4.1: no external
  connections, fixed `Clock` later).
- **`@Autowired`**: Spring injects the real `BookingProperties` bean into the test.
- It proves the **wiring**: `@ConfigurationPropertiesScan` works, and the values come from the
  real `application.yml` (`10m`, `6`, `15s`). It's the test that caught `hold-ttl: 10` = 10 ms.

### How the three test classes fit together

| Test | Starts | Reads application.yml? | Proves | Speed |
| --- | --- | --- | --- | --- |
| `BookingPropertiesTest` | tiny context, 1 bean | no | validation rules | fastest |
| `ProfileGroupsTest` | Spring Boot startup, no beans | yes | profile groups | fast |
| `TicketingApplicationTest` | the whole app | yes | wiring + real values | slowest |

This is the **test pyramid** in small: many cheap, focused tests; few expensive, full-app tests.

## Q8. Check question (3b): `V1` already ran and has a typo. What do you do?

**Learner's answer:** "Create a new file; fixing the old file changes the checksum, so Flyway
refuses to start." ✔ Correct.

- The fix is a **new migration**, e.g. `V2__rename_typo_column.sql` with
  `ALTER TABLE ... RENAME COLUMN ...`. History only moves forward.
- Flyway stores a **checksum** (a fingerprint of the file's content) for every migration it
  has applied, in `flyway_schema_history`. At startup it recomputes them. A changed file gives
  a different checksum, so Flyway stops with a "checksum mismatch" error, on purpose: the
  database no longer matches what the file says.
- **One nuance:** if the migration has only ever run on *your own* local database and was never
  pushed, it's fine to fix the file and recreate your local database
  (`docker compose --profile core down -v`, then `up`). Once it's pushed, someone else or CI may
  have run it, so the file is frozen.

## Q9. Check question (3b): why is a reviewed SQL migration safer than Hibernate `ddl-auto: update`?

**Learner's answer:** "Hibernate guesses the schema from Java classes, and it never deletes or
renames safely." ◐ **Partly.** That explains what's wrong with Hibernate, but not what makes
the migration *safer*. The missing half:

- **A human reviews the exact SQL** in a pull request before it reaches production. With
  `ddl-auto`, the SQL is invented at startup, in production, and nobody ever sees it.
- **Same file, same result everywhere:** laptop, CI, staging and production run identical SQL
  in the same order. `ddl-auto` produces whatever it decides on each database's current state.
- **It can do what Hibernate can't:** move or convert data, rename without losing data, add
  indexes and constraints (like our future seat double-booking guard), and plan rollbacks.
- **History in git:** you can see when and why each change happened.

**Interview line:** "Schema changes are code: versioned, reviewed SQL applied by Flyway in the
same order everywhere. Hibernate only validates that the schema matches the entities
(`ddl-auto: validate`), it never changes it."

## Q10. The 7 new dependencies for 3b: what each one is, and why we need it

Checked 2026-12-05: all 7 are in `apps/ticketing-app/pom.xml` with no `<version>`, and
`./mvnw validate` passes (enforcer: dependency convergence OK). Versions come from the Spring
Boot 4.2 BOM: Flyway 12.11.0, PostgreSQL driver 42.7.14, Testcontainers 2.0.5.

### The big picture: how the app talks to the database

```
our code (later: repositories)
   │   uses
JdbcTemplate / JPA                    ← spring-boot-starter-jdbc
   │   borrows a connection from
HikariCP connection pool              ← spring-boot-starter-jdbc
   │   opens real connections with
PostgreSQL JDBC driver                ← postgresql  (runtime)
   │   network, port 5432
Postgres in Docker  ◄── creates tables at startup ──  Flyway  ← spring-boot-starter-flyway
                                                              + flyway-database-postgresql
```

### Main dependencies (in the production jar)

**1. `spring-boot-starter-jdbc`** [MUST]
- **JDBC** (Java Database Connectivity) is Java's standard API for talking to any SQL database.
- This starter brings **HikariCP**, a *connection pool*: opening a database connection is slow
  (network handshake, login), so the pool opens about 10 at startup and lends them out. Each
  request borrows one and returns it.
- It also brings **`JdbcTemplate`**, a simple way to run SQL from Java (our integration test
  uses it), and Spring's **transaction management** (`@Transactional`).
- Spring Boot **auto-configures** a `DataSource` (the pool) from `spring.datasource.url`,
  `username` and `password`. You write no Java for it.
- Later (Phase 1) JPA/Hibernate sits on top of this; it uses the same pool.

**2. `spring-boot-starter-flyway`** [MUST]
- **Flyway**: runs the `V<n>__*.sql` migrations at startup, before the app accepts traffic.
- Spring Boot auto-configures it: it finds `src/main/resources/db/migration`, uses the app's
  `DataSource`, and runs **before** anything else touches the database. So the schema is always
  up to date before the code that needs it starts.

**3. `flyway-database-postgresql`** [UNDERSTAND]
- Since Flyway 10, support for each database is a **separate plug-in jar**. The Flyway core
  doesn't know Postgres by itself.
- **Without it:** startup fails with "Unsupported Database: PostgreSQL 18.7". A classic upgrade
  surprise worth knowing.

**4. `org.postgresql:postgresql` (scope `runtime`)** [MUST]
- The **JDBC driver**: the code that speaks Postgres's network protocol. JDBC is only the
  standard interface; each database ships its own driver that implements it.
- **Why `runtime` scope:** our code never imports a Postgres class; it only uses the standard
  JDBC/Spring interfaces. So the driver isn't on the **compile** classpath (nobody can
  accidentally depend on Postgres-specific classes), but it's in the jar and present when the
  app **runs** and in tests.

| Scope | Compile `src/main`? | Tests? | In the jar? |
| --- | --- | --- | --- |
| compile (default) | yes | yes | yes |
| `runtime` | **no** | yes | yes |
| `test` | no | yes | no |

### Test dependencies (scope `test`, never in the production jar)

**5. `spring-boot-testcontainers`** [UNDERSTAND]
- Spring Boot's bridge to Testcontainers. It provides **`@ServiceConnection`**: put it on a
  container field, and Spring Boot points the app's `DataSource` at that container
  automatically (URL, user and password), so the test needs no connection settings.

**6. `testcontainers-junit-jupiter`** [UNDERSTAND]
- Ties container lifecycle to JUnit 5: **`@Testcontainers`** on the class and **`@Container`**
  on the field mean "start this container before the tests, stop and delete it afterwards".
- A `static` container field is started **once** for all tests in the class (faster).

**7. `testcontainers-postgresql`** [UNDERSTAND]
- The ready-made **`PostgreSQLContainer`** class: knows how to start the `postgres` image, pick a
  free random port, create a database and user, and wait until Postgres is **ready** (the same
  "running vs healthy" idea from P0-T2).
- Testcontainers 2 moved it to `org.testcontainers.postgresql.PostgreSQLContainer` (version 1
  used `org.testcontainers.containers`). Old tutorials show the old package.

### Why Testcontainers and not our Compose Postgres for tests?
- Tests must **never depend on a developer's local database** (SPEC 7): your dev data could make
  a test pass or fail by accident, and CI has no Compose stack running.
- Each test run gets a **fresh, empty** database and the **same Postgres version** as production
  (`postgres:18.7-alpine`), so "works in tests" means "works in Postgres", unlike an in-memory
  H2 database, which behaves differently.
- Cost: Docker must be running, and the first run downloads the image.

**Interview line:** "The app gets a HikariCP pool and the PostgreSQL driver at runtime; Flyway
migrates the schema at startup. Integration tests run against a real Postgres of the same version
in Testcontainers, wired with `@ServiceConnection`, never against a developer's database or H2."

## Q11. Why do we import `.env` in `application-local.yml` and not in `application.yml`?

`application.yml` applies to **every** profile: `local`, `test`, `it`, `docker`, `prod`. Whatever
we put there runs everywhere. The `.env` file is a **laptop convenience**, so it belongs only
to `local`.

| Profile | Where the database settings come from | Should it read `.env`? |
| --- | --- | --- |
| `local` | your `.env` (shared with Compose) | **yes**: that's its purpose |
| `test` | nowhere: no database at all | no |
| `it` | Testcontainers (`@ServiceConnection`) | no: a stray `.env` could point tests at your dev DB |
| `docker` | environment variables set by Compose | no: Compose already passes them in |
| `prod` | real environment variables or a secret store | **never** |

**Why never in `prod`:**
- **Unclear source of truth.** If prod also read an optional `.env` from its working folder,
  a forgotten file on a server could silently override the real secrets. In production, every
  value should come from one deliberate place.
- **`optional:` hides mistakes.** It means "skip it if missing". Fine on a laptop; in prod you
  want a missing secret to **fail startup** (our fail-fast rule), not to be silently skipped.
- **Security.** Secrets in plain files on servers are easy to leak (backups, copies, logs).
  SPEC 4.4: "Secrets come from environment variables."

**General rule:** `application.yml` holds safe **defaults** that are true everywhere (like the
booking values). Anything environment-specific (hosts, credentials, how secrets are found)
goes in `application-<profile>.yml` or in environment variables.

## Q12. What does `./mvnw -q package -DskipTests` do, and why did we run it before `java -jar`?

| Part | Meaning |
| --- | --- |
| `./mvnw` | Maven through the wrapper (pinned 3.9.16) |
| `-q` | **quiet**: print only errors. Silence means success |
| `package` | run the lifecycle up to `package`: validate → compile → test-compile → (test) → package. Builds `target/ticketing-app-0.1.0-SNAPSHOT.jar` and repackages it as the runnable fat jar |
| `-DskipTests` | sets the property `skipTests=true`: Surefire **compiles** the tests but doesn't **run** them |

**Why before `java -jar`:** `java -jar` runs the **jar file**, not your source folder. Everything
in `src/main/resources` (`application.yml`, `V1__baseline.sql`) is **copied into the jar** at
build time. After you edit V1, the old jar still contains the old V1, until you rebuild. That's
why the drill needed `package` both after breaking V1 and after fixing it.

**Why `-DskipTests` here:** we had just run the full test suite with `verify`, and this run was
only about starting the app. Skipping the tests saves about 15 seconds (and the Testcontainers
start). Never use it to *hide* failing tests: `verify` with tests is still the "am I done?" check.

**`-DskipTests` vs `-Dmaven.test.skip=true`:**
- `-DskipTests`: tests are compiled, not run. Compile errors in tests still fail the build.
- `-Dmaven.test.skip=true`: tests are not even compiled. Faster, but hides broken test code.

**Note on the two runs in the drill:** "No migration necessary" after the fix proves the file
is byte-for-byte back to what was applied: the recomputed checksum matches the stored one again.

## Q13. We added `V1__baseline.sql`, but no code calls Flyway. How does it run?

**Spring Boot auto-configuration does it.** We wrote no Java for Flyway, on purpose.

**The chain, at startup:**
1. `spring-boot-starter-flyway` puts Flyway on the classpath, plus Spring Boot's
   `FlywayAutoConfiguration` class.
2. At startup Spring Boot checks its conditions: *"is Flyway on the classpath, and is there a
   `DataSource` bean?"* Under `local` and `it`, yes, so it creates a `Flyway` object configured
   with our DataSource, plus a bean called **`flywayInitializer`**
   (`FlywayMigrationInitializer`).
3. When `flywayInitializer` is created, it calls **`flyway.migrate()`**.
4. `migrate()` looks in the default location **`classpath:db/migration`**, which is
   `src/main/resources/db/migration` (copied into the jar). Every file named
   `V<version>__<description>.sql` is a migration. It compares them with
   `flyway_schema_history`, validates checksums, and runs the new ones in version order.

**Proof from our own logs:** the checksum drill's stack trace shows the exact chain:
```
Error creating bean with name 'flywayInitializer'
  (FlywayAutoConfiguration$FlywayConfiguration)
at org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer.afterPropertiesSet
at org.flywaydb.core.Flyway.migrate
```

**Why it runs before our code:** Spring Boot makes anything that uses the database (JPA, later)
**depend on** the Flyway initializer. The schema is always migrated before the first query.

**How the `test` profile switches it off:** `application-test.yml` excludes
`FlywayAutoConfiguration` (and the DataSource), so step 2 never happens.

**So the "integration" is three conventions, no code:**
| Convention | Ours |
| --- | --- |
| Flyway starter on the classpath | `spring-boot-starter-flyway` |
| A `DataSource` exists | `spring.datasource.*` in `application-local.yml`, or `@ServiceConnection` in tests |
| Files in the default folder with the naming pattern | `db/migration/V1__baseline.sql` |

Settings can change the defaults when needed, e.g. `spring.flyway.locations`,
`spring.flyway.enabled=false`. We don't need any yet.

**Interview line:** "Spring Boot auto-configures Flyway when it finds Flyway and a DataSource; a
migration initializer runs `migrate()` at startup, before anything uses the database. The only
'integration' is putting correctly named SQL files in `db/migration`."

## Q14. Check questions (3c): why test the Actuator exposure, and why hide health details?

**Learner:** "The test catches mistakes later; hiding details stops attackers learning the
infrastructure." ✔ Both correct.
- **The test:** someone later adds `include: "*"` for debugging, or edits the wrong profile
  file, and prod silently exposes `/env` and `/heapdump`. The test turns that regression into a
  red build before it ships (same idea as the ArchUnit boundary test).
- **Hidden details:** details reveal components and **versions** (`PostgreSQL 18.7`), which
  attackers match against known vulnerabilities. Show less, leak less.

## Q15. `application-prod.yml` uses `${DB_URL}` but imports no `.env`. Where does the value come from?

**From the operating system's environment variables, automatically.** Spring Boot treats
environment variables as one of its property sources (notes Q1: command line > environment
variables > profile YAML > `application.yml`). A placeholder like `${DB_URL}` is looked up in
**all** property sources, including the real environment of the process. No import is needed.

| Profile | How `DB_URL`-style values arrive |
| --- | --- |
| `local` | no real env vars on your laptop, so we **import `.env`** as a convenience (Q11) |
| `prod` | the platform sets real env vars before starting the JVM: Kubernetes Secrets, a cloud secret store, a systemd unit, `docker run -e DB_URL=...` |
| `ProdProfileTest` | `@SpringBootTest(properties = {"DB_URL=...", ...})` pretends to be those env vars ("dummy secrets") |

**Why `${DB_URL}` has no default** (no `${DB_URL:jdbc:...}`): if the platform forgets it,
startup fails with `Could not resolve placeholder 'DB_URL'`, naming exactly what's missing.
A default would silently connect to the wrong database, or to none.

**Try it yourself (PowerShell):**
```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/ticketing"
$env:DB_USERNAME = "ticketing"; $env:DB_PASSWORD = "<your password>"
java -jar apps/ticketing-app/target/ticketing-app-0.1.0-SNAPSHOT.jar --spring.profiles.active=prod
```
The same jar, with only environment variables changed: that's "configuration, not code".

## Q16. Why did the "missing DB_URL" test fail, and what is `RequiredProdSecrets`?

**What the test found (2026-12-05):** starting `prod` without `DB_URL` did stop the app, but
with the wrong message:
```
Failed to instantiate [com.zaxxer.hikari.HikariDataSource]: 'url' must start with "jdbc"
```
- When Spring Boot **binds** settings like `spring.datasource.url`, it does **not** fail on an
  unresolvable `${DB_URL}`. It keeps the text literally, so the URL became the string
  `"${DB_URL}"`, and Hikari complained later about the format.
- The app stopped (good), but the message doesn't say what's missing. In an incident, people
  would debug the URL format instead of the missing variable. SPEC 4.1 asks prod to "fail fast
  on missing secrets", and the test asked for the property name. **The test caught a real gap.**

**The fix: `com.ticketing.config.RequiredProdSecrets`** (written by Claude, plumbing):
```java
@Component
@Profile("prod")
class RequiredProdSecrets implements BeanFactoryPostProcessor, EnvironmentAware {
  static final List<String> REQUIRED = List.of("DB_URL", "DB_USERNAME", "DB_PASSWORD");
  ...
  public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
    // collect every REQUIRED name with no value; if any, throw IllegalStateException listing them
  }
}
```
| Piece | Why |
| --- | --- |
| `@Profile("prod")` | Only exists under `prod`; `local`, `test` and `it` are unaffected |
| `BeanFactoryPostProcessor` | Spring runs these **after reading the configuration but before creating any bean**, so the check happens before the DataSource or Flyway try anything |
| `EnvironmentAware` | Spring hands it the `Environment` (all property sources, including OS environment variables) |
| `StringUtils.hasText` | Missing **and** empty (`DB_URL=`) both count as missing |
| List all missing names | One restart shows every problem, not one per attempt |

**Result:** `Missing required environment variables for the prod profile: [DB_URL, DB_USERNAME, DB_PASSWORD]`.
`Tests run: 22, Failures: 0`, `verify` BUILD SUCCESS.

**Interview line:** "Spring Boot leaves unresolved placeholders as literal text during binding,
so a missing secret surfaces later as a confusing error. In prod I check the required secrets
before any bean is created and list every missing one by name."

## Q17. Under `prod`, why set variables in the terminal? Won't it read `.env`?

**No, on purpose.** Only `application-local.yml` imports `.env` (Q11). Under `prod` Spring Boot
never looks at that file, for the reasons in Q11: one clear source of truth, no silently
skipped secrets, no secret files on servers.

Two details make that visible:
1. **Different names.** `.env` holds `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_DB` (what
   the Postgres *container* needs). `prod` asks for `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` (what
   the *app* needs, wherever the database lives). Even if prod read `.env`, nothing would match.
2. **Proof:** running `prod` without the terminal variables failed with
   `Missing required environment variables for the prod profile: [DB_URL, DB_USERNAME, DB_PASSWORD]`,
   even though `.env` was right there.

**Setting `$env:...` in the terminal simulates the production platform** (Kubernetes Secrets,
`docker run -e`, a cloud secret store), which puts real environment variables into the process
before Java starts. The PowerShell line that reads the password from `.env` is only a shortcut
so you don't type it; the app itself still gets it as an environment variable.

`$env:` values live only in that terminal window. Close it and they're gone (P0-T1 Drill 3).

## Q18. If we deploy to production, how do we set the environment variables?

The jar doesn't care **how** the variables arrive; it only reads its environment at startup.
Each platform has its own way to put them there. The common options, simplest first:

| Where the app runs | How variables are set | Where the secret value lives |
| --- | --- | --- |
| A plain server (VM) with systemd | `EnvironmentFile=/etc/ticketing/app.env` in the service unit | a root-only file on the server (`chmod 600`) |
| Docker on a server | `docker run -e DB_URL=... ` or `--env-file /etc/ticketing/app.env` | same: a protected file, never in the image |
| Docker Compose (our `docker` profile, later) | `environment:` in the service, values from `.env` / `${VAR}` | the server's `.env`, git-ignored |
| Kubernetes (our optional `k8s` profile) | a **Secret** object, referenced with `envFrom: secretRef` in the Deployment | Kubernetes Secrets (or a secret manager that syncs into them) |
| A cloud platform (PaaS) | the platform's "Environment variables" settings page or CLI | the platform's encrypted settings |
| Bigger companies | a **secret manager**: HashiCorp Vault, AWS Secrets Manager, GCP/Azure equivalents. The platform or a sidecar fetches secrets at startup | the secret manager, with access logs and rotation |

**The CI/CD part:** the pipeline (e.g. GitHub Actions) stores deploy credentials as **encrypted
repository secrets** (`${{ secrets.DB_PASSWORD }}`) and passes them to the platform during the
deploy. They never appear in the code, the image or the logs.

**Rules that stay the same everywhere:**
1. Never bake secrets into the jar, the Docker image or git (gitleaks guards git).
2. One source per environment; the app fails fast if one is missing (`RequiredProdSecrets`).
3. Least privilege: the production database user can only reach the `ticketing` database.
4. Rotation: changing a password means updating the secret and restarting; no code change.

**In this project:** we use the free options from the SPEC (no paid services): Compose with the
`docker` profile (Phase 1+), GitHub Actions secrets for CI (P0-T4), and optionally kind or
minikube with Kubernetes Secrets (Phase 4). Real cloud production is out of scope, but the app
is ready for it: same jar, different environment.

## Q19. Check questions (3d): why clear the MDC in `finally`, and why return the request ID?

**Learner:** "Threads are reused, so an uncleared ID leaks into another user's log lines" and
"so the user and support team can raise the issue with it." ✔ Both correct.
- `finally` runs even when the request **throws**. A plain "clear at the end" line would be
  skipped on errors, exactly when clean logs matter most.
- Returning the ID also lets **other services** pass it along: in Phase 4 the gateway forwards
  it to every microservice, so one ID follows a request across the whole system.

## Q20. `RequestIdFilter`, line by line: annotations, the class we extend, the method we override

Status 2026-12-05: written by the learner, `./mvnw verify` → `Tests run: 27, Failures: 0`,
0 Checkstyle violations, BUILD SUCCESS.

### First: what is a servlet filter? [MUST]

Every HTTP request to a Spring MVC app passes through a **chain of filters** before it reaches
your controller, and back through them on the way out:

```
HTTP request
   │
   ▼
[RequestIdFilter]  ← ours, first (HIGHEST_PRECEDENCE)
   │ chain.doFilter(...)
   ▼
[other filters: security (later), encoding, ...]
   │
   ▼
DispatcherServlet → your @RestController method
   │
   ▼ (response travels back up through the same filters)
HTTP response
```
A filter can act **before** (`chain.doFilter` not yet called), **after** (code after it), or
**around** (both, with `try/finally`) the rest of the app. Ours works *around*: set the ID, let
the app run, always clean up. Filters are part of the **Servlet standard** (Jakarta EE), which
Tomcat implements; Spring adds conveniences on top.

### The annotations

**`@Component`** [MUST]
- Marks the class as a **Spring bean**: component scanning (from `@SpringBootApplication` in
  `com.ticketing`) finds it and creates one instance.
- Spring Boot sees that the bean **is a `Filter`** and registers it with the web server
  (Tomcat) automatically. No `web.xml`, no registration code.

**`@Order(Ordered.HIGHEST_PRECEDENCE)`** [UNDERSTAND]
- Filters run in order of their `@Order` value: **lower runs earlier**.
  `HIGHEST_PRECEDENCE` is `Integer.MIN_VALUE`, the earliest possible.
- **Why first:** every other filter (security, later) should already have the request ID in its
  logs. If our filter ran after security, a rejected login would be logged **without** an ID.

### The class we extend: `OncePerRequestFilter` [MUST]

```java
class RequestIdFilter extends OncePerRequestFilter
```
- It's Spring's base class for filters, from `org.springframework.web.filter`.
- **"Once per request":** one HTTP request can pass through the filter chain **more than once**
  inside the server: an internal *forward*, an *error dispatch* (when an exception produces the
  `/error` page) or an *async* dispatch. A plain `Filter` would run again each time and could,
  for example, generate a **second** request ID halfway through. `OncePerRequestFilter` remembers
  (with a request attribute) that it already ran and skips the repeat.
- **Template method pattern:** `OncePerRequestFilter` implements the standard
  `doFilter(ServletRequest, ServletResponse, FilterChain)` itself: it does the "already ran?"
  check and casts the plain servlet types to their HTTP versions. Then it calls **our**
  `doFilterInternal`. We fill in only the interesting step.
- That's why the test calls `filter.doFilter(...)` but we wrote `doFilterInternal(...)`: the test
  goes through the real entry point, including Spring's once-per-request logic.

### The method we override: `doFilterInternal` [MUST]

```java
@Override
protected void doFilterInternal(
    HttpServletRequest request, HttpServletResponse response, FilterChain chain)
    throws ServletException, IOException {
```
| Part | Meaning |
| --- | --- |
| `@Override` | "This replaces a method of the parent class." The compiler checks it really exists, so a typo in the name is a compile error instead of a method that's silently never called |
| `protected` | Same visibility as in the parent: the parent's `doFilter` calls it; outsiders don't |
| `void` | A filter returns nothing; it writes to the `response` object instead |
| `HttpServletRequest request` | The incoming request: headers, URL, method, body. We read `X-Request-Id` from it |
| `HttpServletResponse response` | The outgoing response: we add our header to it |
| `FilterChain chain` | "The rest of the app": the next filters plus your controller. **Calling `chain.doFilter(request, response)` hands the request on.** Not calling it would stop the request here (that's how a security filter rejects a request) |
| `throws ServletException, IOException` | The checked exceptions the servlet API allows; `chain.doFilter` can throw both, and we simply let them pass upward |

### The body, step by step

```java
String requestId = requestIdFrom(request);     // 1. valid incoming ID, or a new UUID
MDC.put(MDC_KEY, requestId);                   // 2. sticky note: "requestId" → "7f3a..."
response.setHeader(HEADER, requestId);         // 3. return it: "X-Request-Id: 7f3a..."
try {
  chain.doFilter(request, response);           // 4. the whole rest of the app runs inside here
} finally {
  MDC.remove(MDC_KEY);                         // 5. always clean up, even on exceptions
}
```
- **Step 3 comes before step 4** on purpose: once the app starts writing the response body,
  headers may already be sent ("committed"), and a header added afterwards is silently lost.
- **`MDC` (from SLF4J)** is a per-**thread** map. Tomcat handles one request on one thread, so
  anything logged on that thread during step 4 can see the ID. The log format decides whether to
  print it (JSON structured logging includes all MDC entries automatically).
- **Names vs values:** `MDC.put(name, value)` and `setHeader(name, value)` take a *name* (our
  constants) and a *value* (the ID). Remove by **name**.

### The fields

```java
static final String HEADER = "X-Request-Id";
static final String MDC_KEY = "requestId";
private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
```
- `static final` = one shared constant for the class. Package-private (no `private`), so the test
  in the same package can use `RequestIdFilter.HEADER` instead of repeating the string.
- `X-Request-Id`: a widely used header name (no official standard); proxies and gateways know it.
- **`SAFE_ID`**: a regular expression compiled **once** (compiling a pattern is relatively costly,
  so never inside the method). `^...$` = the whole value must match; `[A-Za-z0-9-]` = letters,
  digits and `-` only; `{1,64}` = 1 to 64 characters. A UUID (36 chars) fits; newlines, spaces,
  `=` and huge values don't.

### The helper: `requestIdFrom`

```java
private static String requestIdFrom(HttpServletRequest request) {
  String incoming = request.getHeader(HEADER);              // null if the header is missing
  if (incoming != null && SAFE_ID.matcher(incoming).matches()) {
    return incoming;
  }
  return UUID.randomUUID().toString();
}
```
- `private static`: used only here, and needs no object state.
- `incoming != null &&` comes first: `&&` stops at the first `false`, so `matcher(null)` (which
  would throw `NullPointerException`) never runs.
- `UUID.randomUUID()`: a random 128-bit ID like `3f2b8c1e-...`; collisions are practically
  impossible, and it reveals nothing (unlike a counter, which leaks how many requests you get).
- **Why validate at all: log injection.** The header comes from outside. A value with a newline,
  like `"abc\nFAKE LOG LINE level=ERROR"`, could plant fake lines in text logs, to hide an attack
  or frame someone. Rule: **never trust input from outside, even if it "only goes into logs".**

### How the tests exercise it
`RequestIdFilterTest` uses Spring's **mock** request/response objects and a lambda as the
`FilterChain`: the lambda stands in for "the rest of the app" and records `MDC.get("requestId")`
**while it runs**. So the tests can see the ID from inside step 4, and check after the call that
the MDC was cleaned, including when the "app" throws.

**Interview line:** "A `OncePerRequestFilter` at highest precedence takes a validated
`X-Request-Id` or generates a UUID, puts it in the SLF4J MDC so every log line carries it, returns
it in the response, and clears it in `finally` because servlet threads are pooled."

## Q21. JSON logs: the config was right, so why did the JSON test still see plain text?

**The config (learner, `application-prod.yml`):**
```yaml
logging:
  structured:
    format:
      console: ecs
```
Spring Boot's built-in structured logging. `ecs` = Elastic Common Schema field names
(`@timestamp`, `log.level`, `message`, `service.name`...); `logstash` and `gelf` are the other
built-in formats. MDC entries (our `requestId`) become JSON fields automatically.

**What went wrong (2026-12-06):** the test expected a JSON line but captured
`2026-12-06T10:47:40 INFO ... structured logging check` (text), while later in the same run
`TicketingApplicationTest` printed **JSON**, even under the `test` profile.

**Why:** logging (Logback) is **one global setup for the whole JVM**, and every Spring Boot app
that starts **reconfigures it**. All test classes share one JVM, and several start apps with
other profiles (including the failing prod start in the missing-`DB_URL` test). So the test saw
whatever setup the *last* started app left behind. The test was **order-dependent**: pass or
fail depended on which tests ran before it. That's a flaky test, the worst kind.

**The fix (Claude, test design):** the test now starts **its own** `prod` app with
`SpringApplicationBuilder` (pointing at the Testcontainers Postgres), logs **inside** it, and
closes it with try-with-resources. Logging is configured right there, so the test controls the
state it checks. Ran `verify` twice: `Tests run: 29, Failures: 0`, BUILD SUCCESS both times.

**Lessons:**
- A test must **create the state it checks**, never rely on what other tests left behind.
- Watch for **global/static state** in tests: logging, `System` properties, static fields,
  the MDC itself (that's why `RequestIdFilter` clears it), time zones, singletons.
- A test that fails "sometimes" is usually order-dependent or time-dependent. Run it alone and
  in the full suite; if results differ, look for shared state.

**Interview line:** "I had a flaky test because logging is JVM-global and each Spring context
reconfigures it; I fixed it by making the test start the context it asserts on, so it no longer
depends on test order."

## Q22. Logging in Spring Boot: the whole picture, and the local pattern line

### The layers [MUST]

```
your code:   log.info("Seats held for booking {}", bookingId);
                │  SLF4J: the logging API (an interface). Code only ever talks to this.
                ▼
             Logback: the implementation that Spring Boot ships by default
                │  formats each event with a pattern (text) or a structured format (JSON)
                ▼
             console (stdout) → in production, a log collector ships it to ELK / Loki
```
- **SLF4J** = "Simple Logging Facade for Java". Like JDBC for databases: one standard API,
  swappable implementation. Libraries (Hibernate, Tomcat, Flyway) log through it too.
- **Logback** = the engine. `spring-boot-starter` brings it, and Spring Boot configures it from
  `application.yml` (`logging.*`), so we write no `logback.xml`.
- **MDC** belongs to SLF4J; Logback reads it when formatting each line.

### Getting a logger in a class
```java
private static final Logger log = LoggerFactory.getLogger(BookingService.class);
log.info("Seats held for booking {}", bookingId);   // {} placeholder, not string concatenation
```
- `{}` placeholders: the message is only built if the level is enabled (cheap when off), and
  arguments stay separate (structured formats can keep them as fields).
- Never `log.info("..." + secret)`: no passwords, tokens or card numbers in logs.

### Log levels [MUST]
| Level | Use for | Example |
| --- | --- | --- |
| `ERROR` | something failed and needs a human | payment provider unreachable after retries |
| `WARN` | unexpected but handled | retrying a request; deprecated config |
| `INFO` | important business/lifecycle events | app started; booking confirmed |
| `DEBUG` | details for developers | SQL parameters; decision branches |
| `TRACE` | very fine detail | rarely used |

Default level is `INFO`. Per package: `logging.level.com.ticketing: DEBUG`,
`logging.level.org.hibernate.SQL: DEBUG` (SPEC 4.1: SQL logging on in `local`, off in `perf`).

### Text vs JSON, per profile (what we have now)
| Profile | Format | Request ID shown? | Configured in |
| --- | --- | --- | --- |
| `local` | text (Spring Boot default pattern) | **only after adding the pattern line below** | `application-local.yml` |
| `test`, `it` | text | not needed | defaults |
| `prod` (and later `docker`) | JSON, ECS | yes, automatically: every MDC entry becomes a field | `application-prod.yml`: `logging.structured.format.console: ecs` |

### The local pattern line, explained
```yaml
logging:
  pattern:
    level: "%5p [%X{requestId:-}]"
```
- Spring Boot's default console pattern has a slot for the **level** part; `logging.pattern.level`
  replaces just that slot, so date, thread, logger and message stay as they are.
- `%5p` = the level (`p` for priority), padded to 5 characters so columns line up (`INFO `,
  `ERROR`). That's what the slot normally contains.
- `%X{requestId}` = "print the MDC value named `requestId`".
- `:-` = default value after it, here empty: lines logged outside a request (startup, scheduled
  jobs) print `[]` instead of the word `null`.
- Result, locally:
  `2026-12-06T11:02:13 INFO [7f3a9c1e-...] 1234 --- [ticketing] [nio-8080-exec-1] c.t.b.BookingService : Seats held`

**Why only in `local`:** JSON already includes every MDC entry. In text, nothing appears unless
the pattern asks for it, so without this line you'd generate IDs but never see them on your
laptop.

### Rules worth remembering
1. Code logs through **SLF4J**, never `System.out.println` (no level, no MDC, no JSON).
2. One request ID on every line, put in by a filter, cleared in `finally` (Q20).
3. Text for humans (local), JSON for tools (prod).
4. Never log secrets or personal data; log IDs instead.
5. Logging is JVM-global state; tests must set up what they check (Q21).

**Interview line:** "Code logs through SLF4J; Spring Boot configures Logback. Every line carries
a request ID from the MDC; production writes ECS JSON so log tools can filter by field, while
local logs stay readable text with the ID added to the pattern."

## Q23. Check questions (3e): Swagger on local vs prod; why inject a `Clock`?

1. **Learner:** "Swagger exposes the API map to attackers." ◐ That's the prod half. Missing: why
   it's **useful on local**: you can read and **try every endpoint in the browser** without
   curl, and the React/mobile developers use it as live, always-current documentation.
2. **Learner:** a hold test with `Instant.now()` would need a 10-minute sleep or be flaky near
   the boundary; a `Clock` lets a test set "now" to 10:00:00, then 10:10:01, and check exactly.
   ✔ Correct, but nearly word for word from the explanation. In an interview, own words:
   *"I inject a Clock, so tests freeze time and step it forward exactly, instead of sleeping."*

## Q24. `ClockConfig`, `FixedClockTestConfig` and the springdoc settings, explained

Status 2026-12-06: `ClockConfig` written by the learner; `./mvnw verify` →
`Tests run: 33, Failures: 0`, 0 Checkstyle violations, BUILD SUCCESS.

### `ClockConfig` (main code) [MUST]

```java
@Configuration(proxyBeanMethods = false)
class ClockConfig {
  @Bean
  @Profile("!test")
  Clock clock() {
    return Clock.systemUTC();
  }
}
```
| Piece | Meaning |
| --- | --- |
| `@Configuration` | "This class defines beans." Found by component scanning (it's under `com.ticketing`) |
| `proxyBeanMethods = false` | Spring normally wraps `@Configuration` classes in a proxy so that one `@Bean` method calling another returns the same instance. We never do that, so we skip the proxy: slightly faster startup, less magic |
| `class` (no `public`) | Package-private: nothing outside `com.ticketing.config` needs the class itself; Spring can still use it. Same as `RequestIdFilter` |
| `@Bean` | The object this method returns becomes a bean. Any class that asks for a `Clock` (constructor parameter or `@Autowired`) gets this one |
| `@Profile("!test")` | Created in every profile **except** `test` (`!` = not). Under `test`, `FixedClockTestConfig` supplies the clock instead. Without it there would be **two** `Clock` beans and Spring would fail with "expected single matching bean but found 2" |
| `Clock.systemUTC()` | A **static** method of `java.time.Clock` (called through the class name): the real system clock with zone **UTC**, independent of the server's time zone |

### Why a `Clock` at all [MUST]
- Code asks the clock for the time: `Instant.now(clock)`, `LocalDate.now(clock)`, never
  `Instant.now()`. The clock is a **dependency**, like a repository, so it can be swapped.
- **Production:** the real UTC clock. **Tests:** a fixed clock, so time-based rules are checked
  exactly. Phase 1 example: create a hold at 10:00:00 (`Clock.fixed(...)`), then check it's
  still valid at 10:09:59 and expired at 10:10:01 (`Clock.offset(clock, Duration.ofMinutes(10))`),
  with no sleeping and no flakiness.
- **UTC everywhere** (SPEC 2.3 rule 6): times are stored as `timestamptz` in UTC; time zones
  only matter for *display* (a show's venue time zone).

### `FixedClockTestConfig` (test code only) [UNDERSTAND]
```java
@Configuration(proxyBeanMethods = false)
@Profile("test")
public class FixedClockTestConfig {
  public static final Instant NOW = Instant.parse("2030-01-01T10:00:00Z");

  @Bean
  Clock clock() {
    return Clock.fixed(NOW, ZoneOffset.UTC);
  }
}
```
- Lives in `src/test/java`, so it's **never in the production jar**, but `@SpringBootTest` scans
  test classes too, so the `test` profile picks it up.
- `Clock.fixed(NOW, UTC)`: a clock that **always** returns the same instant. A year in the future
  (2030) makes "this came from the fake clock" obvious in any output.
- `NOW` is public so tests can compare against it (`TicketingApplicationTest`).
- The pair `@Profile("!test")` / `@Profile("test")` guarantees exactly one `Clock` in every profile.

**Tests:** `TicketingApplicationTest` (`test`): zone is UTC and `Instant.now(clock)` equals
`2030-01-01T10:00:00Z`. `ProdProfileTest` (`prod`): zone is UTC and the clock is within 5 seconds
of real time.

### springdoc (OpenAPI + Swagger UI) [UNDERSTAND]
- Root `pom.xml`: `springdoc.version` 3.2.1 + a `dependencyManagement` entry (not in the Spring
  Boot BOM, so pinned by us, ADR-001). springdoc 3.2.1 is built against Spring Boot 4.2.0.
- App `pom.xml`: `springdoc-openapi-starter-webmvc-ui`, no version.
- `application.yml` (all profiles): `springdoc.api-docs.enabled: false` and
  `springdoc.swagger-ui.enabled: false`; **secure by default**.
- `application-local.yml`: both `true`, so `http://localhost:8080/swagger-ui.html` and
  `/v3/api-docs` work on your laptop.
- `ProdProfileTest`: `/swagger-ui.html` and `/v3/api-docs` → 404 under `prod`.

**Interview line:** "The app never calls `Instant.now()` directly; it injects a `java.time.Clock`.
Production gets `Clock.systemUTC()`, tests get a fixed clock, so time rules like hold expiry are
tested exactly. API docs are generated by springdoc and only exposed in `local`; a prod test proves
they return 404."

## Q25. P0-T3 quiz: model answers (answered by Claude at the learner's request, 2026-12-06)

**Q1. `@ConfigurationProperties` + `@Validated` vs `@Value`; what happened with `hold-ttl: 10`?**
`@Value` injects one string-keyed value per field, scattered across classes, with no
validation; a typo or bad value shows up only when that code runs. A `@ConfigurationProperties`
record groups a whole settings block in one typed, immutable place, Spring converts values
(`"10m"` → `Duration`), and `@Validated` checks the rules **at startup**, so a bad value fails the
deploy. `hold-ttl: 10` became **10 milliseconds** (a bare number is milliseconds for
`Duration`); the app started because `@NotNull` was satisfied, and only the test comparing the
real YAML value caught it. Fix: `@DurationMin(minutes = 1)`, so it now fails at startup in
every environment.

**Q2. Why a no-database `test` profile *and* Testcontainers integration tests?**
They answer different questions at different costs. The `test` profile (DataSource and Flyway
excluded) keeps unit and slice tests fast and runnable without Docker; most tests should be this
kind (test pyramid). Testcontainers tests prove the parts that only a real database can: Flyway
migrations, SQL, constraints, Postgres-specific behaviour, against the same version as
production. Only fast tests would miss database bugs; only database tests would make every run
slow and need Docker everywhere.

**Q3. Comment typo fixed in `V1__baseline.sql`, CI green, production won't start. Why?**
Flyway stores a checksum of every applied migration. Production had already run V1, so the
edited file's checksum no longer matched: "Migration checksum mismatch for migration version 1",
and the app refused to start. CI was green because Testcontainers starts an **empty** database
each run, where V1 is applied fresh and its checksum always matches; the mismatch only exists on
databases that ran the old file. They should never edit an applied migration: leave the comment,
or fix forward with a new `V2__...`. If the edit already shipped: revert the file to its exact
original content (or, after checking the database really matches, `flyway repair`). The rule is
protected by code review, since tests can't see it.
