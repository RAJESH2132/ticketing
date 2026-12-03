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
