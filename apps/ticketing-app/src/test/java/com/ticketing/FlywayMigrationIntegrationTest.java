package com.ticketing;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Flyway applied every migration, in order, to a real Postgres (shared container). */
class FlywayMigrationIntegrationTest extends PostgresIntegrationTest {

  @Autowired JdbcTemplate jdbc;

  @Test
  void should_applyAllMigrationsInOrder_when_appStartsOnEmptyDatabase() {
    List<String> applied =
        jdbc.queryForList(
            "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
            String.class);

    assertThat(applied).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11");
  }
}
