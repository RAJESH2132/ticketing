# Spring Profiles and Typed Configuration

## 1. What and Why

- One jar runs everywhere; only configuration changes between environments, never code.
  Exactly one environment profile is active (`local`, `test`, `prod`...), and profile groups
  switch on feature profiles such as `mock-oidc` automatically.
- Settings are loaded in layers: `application.yml` for defaults, `application-<profile>.yml`
  on top, then environment variables, then command-line arguments. The highest source wins.
- Every `ticketing.*` setting is bound to a Java record with `@ConfigurationProperties`,
  using real types such as `Duration`, instead of `@Value` strings spread through the code.
- `@Validated` checks the settings at startup. A missing or invalid value stops the app with
  a message naming the property, so a config mistake becomes a deploy failure, not a bug
  in production.
- Profiles may relax CORS, logging, token lifetimes and Swagger, but never authentication.

## 2. Minimal How

```
src/main/resources/
  application.yml          defaults for every profile: groups, ticketing.booking.*, safe Actuator/springdoc
  application-local.yml    laptop: .env import, datasource, Actuator + Swagger open, request-ID log pattern
  application-test.yml     no database: DataSource + Flyway auto-configuration excluded
  application-prod.yml     secrets from env vars (no defaults), JSON logs
src/main/java/com/ticketing/
  TicketingApplication     @SpringBootApplication + @ConfigurationPropertiesScan
  booking/internal/BookingProperties   @ConfigurationProperties("ticketing.booking") @Validated record
```

```java
@ConfigurationProperties("ticketing.booking")
@Validated
public record BookingProperties(
    @NotNull @DurationMin(minutes = 1) Duration holdTtl,
    @Min(1) @Max(10) int maxSeatsPerBooking,
    @NotNull Duration expiryScanInterval) {}
```
```yaml
spring:
  profiles:
    group:
      local: [mock-oidc, mock-payment, mailpit, redis-ratelimit]
      prod:  [real-oidc, redis-ratelimit, observability]
```
- Run with a profile: `--spring.profiles.active=local` (or env var `SPRING_PROFILES_ACTIVE`).
- Priority: command line > environment variables > `application-<profile>.yml` > `application.yml`.
- Relaxed binding: `hold-ttl`, `holdTtl` and `TICKETING_BOOKING_HOLDTTL` are the same setting.

## 3. How It Breaks

- **Validation silently off:** `@Validated` missing, or no validation starter on the classpath.
  The annotations stay in the code and check nothing (drill 1).
- **Unit-less duration:** `hold-ttl: 10` binds as 10 **milliseconds**; the app starts happily
  (drill 2).
- **Unresolved placeholder kept as text:** binding leaves `${DB_URL}` literally when the variable
  is missing, and the error appears later and unclearly (`'url' must start with "jdbc"`).
- **Record never registered:** no `@ConfigurationPropertiesScan`, so injecting it fails with
  "no bean of type".
- **YAML mistakes:** wrong indentation, tabs, or `${...}` unquoted inside `{ }` / `[ ]` (parse error).
- **Two beans of one type across profiles** (e.g. two `Clock`s) when profiles overlap.
- **Settings nobody reads:** copying a whole config tree before the features exist; typos there
  are never validated.

## 4. How To Handle

- One `@ConfigurationProperties` record per settings block, `@Validated`, with real types
  (`Duration`, `int`) and limits (`@DurationMin`, `@Min`, `@Max`).
- A test per rule that proves **bad input is rejected** (`ApplicationContextRunner`), plus one
  full-app test comparing the **real** YAML values.
- Secure and safe defaults in `application.yml`; each profile file only overrides what differs.
- Required production secrets checked before any bean (`RequiredProdSecrets`).
- Add a settings block together with the feature and record that read it.

## 5. How To Check

### 5b. Break-it drills (run by the learner)

1. **Remove `@Validated` from `BookingProperties`** (2026-12-03).
   ```
   BookingPropertiesTest  Tests run: 3, Failures: 2
   should_failStartup_when_holdTtlIsMissing            Expecting <Started application ...> to have failed
   should_failStartup_when_maxSeatsPerBookingIsOutOfRange   ... but context started successfully
   should_bindTypedValues_when_allPropertiesAreValid   passed
   TicketingApplicationTest  passed   (application.yml has valid values)
   Tests run: 12, Failures: 2 → BUILD FAILURE
   ```
   Without `@Validated`, the `@NotNull`, `@Min` and `@Max` annotations are still in the code but
   **nothing checks them**: the app starts with `holdTtl = null` or 50 seats. Only the
   failure-path tests noticed; the happy-path tests stayed green. In production this would
   surface later as a `NullPointerException` on the first booking, or as one user holding
   50 seats. Lesson: every validation rule needs a test that proves it **rejects** bad input.
2. **A duration without a unit** `hold-ttl: 10` instead of `10m` (2026-12-03).
   ```
   BookingPropertiesTest  Tests run: 3, Failures: 0      (unit tests set their own values)
   TicketingApplicationTest.should_bindBookingDefaultsFromApplicationYml_when_appStarts
   expected: 10M
    but was: 0.01S
   Tests run: 12, Failures: 1 → BUILD FAILURE
   ```
   A bare number becomes a `Duration` in **milliseconds** by default: `10` → 10 ms. The app
   **starts happily**, because `@NotNull` is satisfied. Seats would be released after 10 ms, so
   every hold would expire before payment. Only the test that compared the **actual value**
   caught it. Lesson: validation checks that a value is *present and in range*; it doesn't
   know what you *meant*. Hardening: a minimum, such as `@DurationMin(minutes = 1)`, turns this
   into a startup failure too, even when the value comes from an environment variable in
   production, where no test runs.
   **Fix kept (2026-12-03):** test `should_failStartup_when_holdTtlIsTooShort` (`hold-ttl=10`)
   → red first (`Tests run: 13, Failures: 1 ... to have failed`), then
   `@DurationMin(minutes = 1)` on `holdTtl` → `Tests run: 13, Failures: 0`, `verify` BUILD SUCCESS.
   Now a unit-less value fails startup in every environment, not only in tests.

## 6. Trade-offs

- **Records + `@ConfigurationProperties` vs `@Value`:** typed, validated, one place per block,
  testable in isolation; costs a small class per block. `@Value` is fine only for a one-off.
- **Profile files vs environment variables:** files are reviewed in git and show intent;
  env vars are needed for secrets and per-server values. We use both: files for shape, env for
  values that differ per deployment.
- **Profile groups:** one switch per environment, consistent feature sets; but the expansion is
  implicit, so it's tested (`ProfileGroupsTest`).
- **Fail at startup:** a bad value blocks the deploy (good), but a too-strict rule can block a
  legitimate change; limits must reflect real business rules.

## 7. Interview Line

**30 seconds:** "Same jar everywhere; behaviour changes only through profiles and environment
variables. Settings are typed records bound with `@ConfigurationProperties` and validated at
startup, so a missing or invalid value fails the deploy instead of a request in production.
Profile groups switch feature sets per environment, and tests prove both valid binding and
rejection of bad values."

**3 minutes:** add (1) the property-source priority and relaxed binding; (2) the
`hold-ttl: 10` drill: 10 ms, app started, only the value-comparing test caught it, fixed with
`@DurationMin`; (3) removing `@Validated` turns rules off silently, so failure-path tests are
essential; (4) unresolved placeholders stay literal during binding, hence `RequiredProdSecrets`;
(5) testing with `ApplicationContextRunner` vs `@SpringBootTest`.
