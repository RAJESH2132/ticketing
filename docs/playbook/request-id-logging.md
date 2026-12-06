# Request ID and JSON Logging

## 1. What and Why

- Every HTTP request gets a request ID: the caller's `X-Request-Id` header if it's valid,
  otherwise a new UUID. The ID goes into the MDC, so the logging library adds it to every log
  line written while that request is handled, in any class, without passing it around.
- The ID is returned in the `X-Request-Id` response header, so a user, the support team or
  another service can quote it, and one search finds the whole story of that request.
- The filter clears the MDC in a `finally` block. Server threads are reused, so a leftover ID
  would end up on another user's log lines.
- An incoming ID is never trusted blindly: only short IDs made of safe characters are kept.
  Anything else is replaced, so a caller can't inject fake log lines or huge values.
- Production logs are JSON (Spring Boot structured logging), so log tools filter by field
  (`requestId`, `log.level`) instead of parsing text. Local logs stay plain text for humans.

## 5. How To Check

### 5a. Evidence (2026-12-05/06)

- `RequestIdFilterTest` (5 unit tests, learner's filter): new ID when missing, valid incoming ID
  kept, unsafe `"abc\nFAKE LOG LINE level=ERROR"` replaced, MDC cleared after the request and
  after an exception.
- `ProdProfileTest`: `/actuator/health` returns an `X-Request-Id` header in the real app.
- JSON logs under `prod` (`logging.structured.format.console: ecs`):
  `{"@timestamp":"...","log":{"level":"INFO",...},"service":{"name":"ticketing"},"message":"...","ecs":{"version":"8.11"}}`.
  The first version of the JSON test was order-dependent (logging is JVM-global); fixed by
  starting its own prod app inside the test (notes Q21).
- `./mvnw verify` twice in a row: `Tests run: 29, Failures: 0`, BUILD SUCCESS.
