package com.ticketing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Starts the real app against a throwaway Postgres in Docker (Testcontainers), same version as our
 * Compose file, and checks that Flyway applied the migrations. Never uses your dev database.
 */
@SpringBootTest
@ActiveProfiles("it")
@Testcontainers
class FlywayMigrationIntegrationTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine");

  @Autowired JdbcTemplate jdbc;

  @Test
  void should_applyBaselineMigration_when_appStartsOnEmptyDatabase() {
    List<String> applied =
        jdbc.queryForList(
            "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
            String.class);

    assertThat(applied).containsExactly("1");
  }
}
