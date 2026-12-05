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
