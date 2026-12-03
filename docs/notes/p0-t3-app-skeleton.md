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
