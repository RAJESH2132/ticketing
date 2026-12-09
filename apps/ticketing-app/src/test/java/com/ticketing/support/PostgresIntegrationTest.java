package com.ticketing.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for full-app integration tests (`it` profile, SPEC 4.1): the real app on a random port
 * against one shared Postgres container, started once for the whole test run (singleton pattern,
 * SPEC 7.9 "reusable singleton containers"). Tests must not depend on each other's data: use unique
 * values (e.g. random emails).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("it")
public abstract class PostgresIntegrationTest {

  @ServiceConnection
  static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

  static {
    POSTGRES.start();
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

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
  }
}
