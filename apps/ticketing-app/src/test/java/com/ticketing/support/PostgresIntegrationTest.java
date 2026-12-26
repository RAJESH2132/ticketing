package com.ticketing.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base class for full-app integration tests (`it` profile, SPEC 4.1): the real app on a random port
 * against one shared Postgres container, started once for the whole test run (singleton pattern,
 * SPEC 7.9 "reusable singleton containers"). Tests must not depend on each other's data: use unique
 * values (e.g. random emails).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"it", "mock-oidc"})
public abstract class PostgresIntegrationTest {

  @ServiceConnection
  static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

  /**
   * A real OIDC provider for tests (P1-T2): plays Google at /google and Microsoft at /microsoft.
   * interactiveLogin = a login form where the test chooses the user (username = sub) and the claims
   * (email, email_verified, name), exactly as done by hand in notes p1-t2 Q5.
   */
  static final GenericContainer<?> MOCK_OIDC =
      new GenericContainer<>(DockerImageName.parse("ghcr.io/navikt/mock-oauth2-server:7.0.2"))
          .withEnv("JSON_CONFIG", "{\"interactiveLogin\": true}")
          .withExposedPorts(8080)
          .waitingFor(Wait.forHttp("/default/.well-known/openid-configuration"));

  static {
    POSTGRES.start();
    MOCK_OIDC.start();
  }

  /** application-mock-oidc.yml builds the issuer URLs from MOCK_OIDC_URL (default: Compose). */
  @DynamicPropertySource
  static void mockOidc(DynamicPropertyRegistry registry) {
    registry.add("MOCK_OIDC_URL", PostgresIntegrationTest::mockOidcUrl);
  }

  /** e.g. http://localhost:54321 ; "Google" is mockOidcUrl() + "/google". */
  protected static String mockOidcUrl() {
    return "http://" + MOCK_OIDC.getHost() + ":" + MOCK_OIDC.getMappedPort(8080);
  }

  private final HttpClient http = HttpClient.newHttpClient();

  @Value("${local.server.port}")
  private int port;

  protected HttpResponse<String> get(String path) throws IOException, InterruptedException {
    return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
  }

  protected HttpResponse<String> getWithBearer(String path, String accessToken)
      throws IOException, InterruptedException {
    HttpRequest request =
        request(path).header("Authorization", "Bearer " + accessToken).GET().build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  /**
   * Any HTTP method (P1-T3 role matrix). accessToken null = anonymous (no Authorization header);
   * json null = no body; extra headers as name/value pairs, e.g. ("User-Agent", "Phone").
   */
  protected HttpResponse<String> call(
      String method, String path, String accessToken, String json, String... headers)
      throws IOException, InterruptedException {
    HttpRequest.Builder builder = request(path);
    if (headers.length > 0) {
      builder.headers(headers);
    }
    if (accessToken != null) {
      builder.header("Authorization", "Bearer " + accessToken);
    }
    if (json != null) {
      builder.header("Content-Type", "application/json");
    }
    builder.method(
        method,
        json == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(json));
    return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** Reads one string field from a flat JSON body, e.g. jsonField(body, "accessToken"). */
  protected static String jsonField(String json, String field) {
    java.util.regex.Matcher matcher =
        java.util.regex.Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
    if (!matcher.find()) {
      throw new AssertionError("No string field '" + field + "' in: " + json);
    }
    return matcher.group(1);
  }

  protected HttpResponse<String> postJson(String path, String json)
      throws IOException, InterruptedException {
    HttpRequest request =
        request(path)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  /**
   * POST with no body and a Cookie header, e.g. postWithCookie("/api/v1/auth/refresh", "rt=...").
   */
  protected HttpResponse<String> postWithCookie(String path, String cookieHeader)
      throws IOException, InterruptedException {
    HttpRequest request =
        request(path)
            .header("Cookie", cookieHeader)
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  /** POST with no body and any headers, given as name/value pairs: ("Origin", "http://..."). */
  protected HttpResponse<String> postWithHeaders(String path, String... nameValuePairs)
      throws IOException, InterruptedException {
    HttpRequest request =
        request(path).headers(nameValuePairs).POST(HttpRequest.BodyPublishers.noBody()).build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  /** Our frontend's origin (ticketing.security.cors-allowed-origins). */
  protected static final String FRONTEND_ORIGIN = "http://localhost:5173";

  /** Any value works for double-submit as long as cookie and header carry the same one. */
  protected static final String CSRF_TOKEN = "test-csrf-token";

  /**
   * A cookie-endpoint call exactly as our frontend makes it (step 1d): refresh cookie, CSRF cookie
   * + matching X-XSRF-TOKEN header, and our Origin. Pass null to send no refresh cookie.
   */
  protected HttpResponse<String> postFromFrontend(String path, String refreshToken)
      throws IOException, InterruptedException {
    String cookies =
        (refreshToken == null ? "" : "rt=" + refreshToken + "; ") + "XSRF-TOKEN=" + CSRF_TOKEN;
    return postWithHeaders(
        path, "Cookie", cookies, "X-XSRF-TOKEN", CSRF_TOKEN, "Origin", FRONTEND_ORIGIN);
  }

  /** The full Set-Cookie header for one cookie name (value plus attributes), or fails. */
  protected static String setCookieHeader(HttpResponse<String> response, String name) {
    return response.headers().allValues("Set-Cookie").stream()
        .filter(header -> header.startsWith(name + "="))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No Set-Cookie for '" + name + "'"));
  }

  /** Only the value of a cookie set by the response, e.g. the raw refresh token. */
  protected static String cookieValue(HttpResponse<String> response, String name) {
    String header = setCookieHeader(response, name);
    int end = header.indexOf(';');
    return header.substring(name.length() + 1, end < 0 ? header.length() : end);
  }

  @Autowired private JdbcTemplate supportJdbc;

  /**
   * P1-T4+: registers a fresh user (gets USER), grants the extra roles straight in the database,
   * logs in and returns the access token. e.g. tokenWithRoles("ORGANIZER").
   */
  protected String tokenWithRoles(String... extraRoles) throws IOException, InterruptedException {
    String email = "user-" + UUID.randomUUID() + "@example.com";
    String password = "correct horse battery";
    HttpResponse<String> registered =
        postJson(
            "/api/v1/auth/register",
            """
            {"email": "%s", "password": "%s", "displayName": "Test User"}
            """
                .formatted(email, password));
    if (registered.statusCode() != HttpStatus.CREATED.value()) {
      throw new AssertionError("register failed: " + registered.body());
    }
    UUID userId = UUID.fromString(jsonField(registered.body(), "id"));
    for (String role : extraRoles) {
      supportJdbc.update("INSERT INTO user_roles (user_id, role) VALUES (?, ?)", userId, role);
    }
    HttpResponse<String> login =
        postJson(
            "/api/v1/auth/login",
            """
            {"email": "%s", "password": "%s"}
            """
                .formatted(email, password));
    return jsonField(login.body(), "accessToken");
  }

  /** Full URL of a path on the running app, e.g. appUrl("/oauth2/authorization/google"). */
  protected String appUrl(String path) {
    return "http://localhost:" + port + path;
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
  }
}
