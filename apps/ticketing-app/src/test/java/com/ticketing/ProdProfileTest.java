package com.ticketing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.support.TestRsaKeys;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Boots the real app under the `prod` profile with dummy secrets (SPEC 4.4 rule 3) and checks from
 * the outside, over HTTP, what a stranger could reach.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "DB_URL=jdbc:postgresql://replaced-by-testcontainers/unused",
      "DB_USERNAME=dummy",
      "DB_PASSWORD=dummy",
      // social login (P1-T2): prod reads the client registrations from the environment
      "GOOGLE_CLIENT_ID=dummy-google-client",
      "GOOGLE_CLIENT_SECRET=dummy-google-secret",
      "MICROSOFT_CLIENT_ID=dummy-microsoft-client",
      "MICROSOFT_CLIENT_SECRET=dummy-microsoft-secret"
    })
@ActiveProfiles("prod")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class ProdProfileTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine");

  /** Dummy JWT keys as PEM text, the way prod receives them from the environment. */
  @DynamicPropertySource
  static void jwtKeys(DynamicPropertyRegistry registry) {
    registry.add("JWT_PRIVATE_KEY", () -> TestRsaKeys.PRIVATE_PEM);
    registry.add("JWT_PUBLIC_KEY", () -> TestRsaKeys.PUBLIC_PEM);
  }

  private final HttpClient http = HttpClient.newHttpClient();

  @Value("${local.server.port}")
  int port;

  private HttpResponse<String> get(String path) throws IOException, InterruptedException {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void should_reportUpWithoutDetails_when_healthIsCalledInProd() throws Exception {
    HttpResponse<String> response = get("/actuator/health");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).contains("\"status\":\"UP\"").doesNotContain("components", "db");
  }

  /**
   * Two locks: Spring Security answers 401 (no token), and even with a token the endpoint is not
   * exposed (404). Either way a stranger gets nothing.
   */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "/actuator/env",
        "/actuator/configprops",
        "/actuator/beans",
        "/actuator/mappings",
        "/actuator/heapdump",
        "/actuator/flyway"
      })
  void should_notExposeSensitiveActuatorEndpoint_when_calledInProd(String path) throws Exception {
    assertThat(get(path).statusCode()).isIn(401, 404);
  }

  /** Swagger paths are permitted by security, so this proves springdoc itself is off in prod. */
  @ParameterizedTest
  @ValueSource(strings = {"/swagger-ui.html", "/v3/api-docs"})
  void should_return404_when_swaggerIsCalledInProd(String path) throws Exception {
    assertThat(get(path).statusCode()).isEqualTo(404);
  }

  @Test
  void should_useRealUtcClock_when_profileIsProd(@Autowired Clock clock) {
    assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
    assertThat(Duration.between(Instant.now(clock), Instant.now()).abs())
        .isLessThan(Duration.ofSeconds(5));
  }

  @Test
  void should_returnRequestIdHeader_when_anyRequestIsMade() throws Exception {
    assertThat(get("/actuator/health").headers().firstValue("X-Request-Id")).isPresent();
  }

  @Test
  void should_writeJsonLogLinesWithRequestId_when_profileIsProd(CapturedOutput output) {
    // Logging is configured JVM-wide by whichever app started last, so this test starts its own
    // prod app (logging set up right here), logs inside it, and closes it: no dependence on
    // test order.
    try (ConfigurableApplicationContext prodApp =
        new SpringApplicationBuilder(TicketingApplication.class)
            .profiles("prod")
            // a real web app like prod (Spring Security's HttpSecurity exists only in web apps),
            // on a random free port so it never clashes with the main test app
            .web(WebApplicationType.SERVLET)
            .properties(
                Map.ofEntries(
                    Map.entry("server.port", "0"),
                    Map.entry("DB_URL", postgres.getJdbcUrl()),
                    Map.entry("DB_USERNAME", postgres.getUsername()),
                    Map.entry("DB_PASSWORD", postgres.getPassword()),
                    Map.entry("JWT_PRIVATE_KEY", TestRsaKeys.PRIVATE_PEM),
                    Map.entry("JWT_PUBLIC_KEY", TestRsaKeys.PUBLIC_PEM),
                    Map.entry("GOOGLE_CLIENT_ID", "dummy-google-client"),
                    Map.entry("GOOGLE_CLIENT_SECRET", "dummy-google-secret"),
                    Map.entry("MICROSOFT_CLIENT_ID", "dummy-microsoft-client"),
                    Map.entry("MICROSOFT_CLIENT_SECRET", "dummy-microsoft-secret")))
            .run()) {
      MDC.put("requestId", "json-check-42");
      try {
        LoggerFactory.getLogger(ProdProfileTest.class).info("structured logging check");
      } finally {
        MDC.remove("requestId");
      }
    }

    String line =
        output
            .getOut()
            .lines()
            .filter(l -> l.contains("structured logging check"))
            .findFirst()
            .orElseThrow();
    assertThat(line).startsWith("{").endsWith("}").contains("\"requestId\":\"json-check-42\"");
  }

  @Test
  void should_failStartupNamingEveryMissingSecret_when_secretsAreMissingInProd() {
    assertThatThrownBy(() ->
            new SpringApplicationBuilder(TicketingApplication.class)
                .profiles("prod")
                .web(WebApplicationType.NONE)
                .run()
                .close())
        .hasStackTraceContaining("DB_URL")
        .hasStackTraceContaining("JWT_PRIVATE_KEY")
        .hasStackTraceContaining("JWT_PUBLIC_KEY")
        .hasStackTraceContaining("GOOGLE_CLIENT_ID")
        .hasStackTraceContaining("MICROSOFT_CLIENT_SECRET");
  }
}
