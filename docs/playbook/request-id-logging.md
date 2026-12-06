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

## 2. Minimal How

```java
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestIdFilter extends OncePerRequestFilter {
  static final String HEADER = "X-Request-Id";
  static final String MDC_KEY = "requestId";
  private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9-]{1,64}$");

  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain chain) throws ServletException, IOException {
    String requestId = requestIdFrom(request);   // valid header, or a new UUID
    MDC.put(MDC_KEY, requestId);
    response.setHeader(HEADER, requestId);       // before the body is written
    try {
      chain.doFilter(request, response);
    } finally {
      MDC.remove(MDC_KEY);                       // threads are pooled
    }
  }
}
```
```yaml
# application-prod.yml: JSON lines, every MDC entry becomes a field
logging:
  structured:
    format:
      console: ecs
# application-local.yml: text, with the ID added to the level slot
logging:
  pattern:
    level: "%5p [%X{requestId:-}]"
```
- Code logs through SLF4J (`LoggerFactory.getLogger(...)`, `{}` placeholders); Spring Boot
  configures Logback; no `logback.xml`.

## 3. How It Breaks

- **MDC not cleared:** the ID leaks onto the next request served by the same thread.
- **Trusting the header:** `X-Request-Id` with a newline lets a caller forge log lines; a huge
  value bloats every line.
- **Header set after the body:** the response is already committed and the header is lost.
- **ID not printed:** text patterns don't show MDC values unless asked (`%X{requestId}`).
- **Async work:** a new thread doesn't inherit the MDC; logs from `@Async` or executors lose
  the ID unless it's copied (Phase 2/3).
- **Order-dependent logging tests:** logging is JVM-global; a test that relies on a previous
  context's setup is flaky.
- **Secrets in logs:** logging tokens, passwords or full request bodies.

## 4. How To Handle

- Filter at highest precedence, `try/finally` cleanup, validated incoming ID, header before
  `chain.doFilter`.
- Unit tests with mock request/response and a lambda chain observing the MDC, including the
  exception path.
- JSON in prod, text with `%X{requestId}` locally.
- A logging test creates the context it asserts on.
- Phase 3: copy the MDC into async tasks and Kafka headers; Phase 5: trace IDs (OpenTelemetry).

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

## 6. Trade-offs

- **Own request ID vs distributed tracing (OpenTelemetry trace ID):** our filter is tiny and
  dependency-free; tracing adds spans and timing across services. Later the two coexist (or the
  trace ID replaces it).
- **Accepting the caller's ID** lets a gateway or client correlate across systems, at the cost
  of validation; generating always would be simpler but break correlation.
- **JSON logs:** great for tools, hard to read by eye; hence text locally.
- **ECS vs Logstash format:** pick what the log platform expects; switching is one setting.

## 7. Interview Line

**30 seconds:** "A `OncePerRequestFilter` at highest precedence takes a validated `X-Request-Id`
or generates a UUID, puts it in the SLF4J MDC so every log line carries it, returns it in the
response header, and clears it in `finally` because servlet threads are pooled. Production logs
are ECS JSON so tools can filter by request ID; local logs are text with the ID in the pattern."

**3 minutes:** add (1) why `OncePerRequestFilter` (error and forward dispatches); (2) log
injection and the safe-ID pattern; (3) why the header is set before `chain.doFilter`; (4) the
flaky JSON test caused by JVM-global logging and how making the test own its context fixed it;
(5) MDC and async threads, and the move to trace IDs.
