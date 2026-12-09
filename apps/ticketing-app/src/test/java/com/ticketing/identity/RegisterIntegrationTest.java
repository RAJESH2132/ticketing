package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** POST /api/v1/auth/register against the real app and a real Postgres. */
class RegisterIntegrationTest extends PostgresIntegrationTest {

  private static final String REGISTER = "/api/v1/auth/register";
  private static final String GOOD_PASSWORD = "correct horse battery";

  @Autowired JdbcTemplate jdbc;

  /** Every test uses its own email, so tests never depend on each other's data. */
  private final String email = "user-" + UUID.randomUUID() + "@example.com";

  private static String body(String email, String password) {
    return """
    {"email": "%s", "password": "%s", "displayName": "Ana"}
    """
        .formatted(email, password);
  }

  @Test
  void should_return201WithoutPassword_when_registrationIsValid() throws Exception {
    HttpResponse<String> response = postJson(REGISTER, body(email, GOOD_PASSWORD));

    assertThat(response.statusCode()).isEqualTo(201);
    assertThat(response.body())
        .contains("\"id\"", "\"email\":\"" + email + "\"", "\"displayName\":\"Ana\"")
        .doesNotContain("password", GOOD_PASSWORD);
  }

  @Test
  void should_storeOnlyABcryptHash_when_userRegisters() throws Exception {
    postJson(REGISTER, body(email, GOOD_PASSWORD));

    String storedHash =
        jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
    assertThat(storedHash).startsWith("$2").isNotEqualTo(GOOD_PASSWORD);
    assertThat(new BCryptPasswordEncoder().matches(GOOD_PASSWORD, storedHash)).isTrue();
  }

  @Test
  void should_return409EmailTaken_when_emailIsRegisteredInAnyLetterCase() throws Exception {
    postJson(REGISTER, body(email, GOOD_PASSWORD));

    HttpResponse<String> again = postJson(REGISTER, body(email.toUpperCase(), GOOD_PASSWORD));

    assertThat(again.statusCode()).isEqualTo(409);
    assertThat(again.body()).contains("EMAIL_TAKEN");
  }

  @Test
  void should_return400_when_passwordIsShorterThan12Characters() throws Exception {
    assertThat(postJson(REGISTER, body(email, "short-pw-11")).statusCode()).isEqualTo(400);
  }

  @Test
  void should_return400_when_passwordIsLongerThan72Characters() throws Exception {
    assertThat(postJson(REGISTER, body(email, "x".repeat(73))).statusCode()).isEqualTo(400);
  }

  @Test
  void should_return400_when_emailIsInvalid() throws Exception {
    assertThat(postJson(REGISTER, body("not-an-email", GOOD_PASSWORD)).statusCode()).isEqualTo(400);
  }
}
