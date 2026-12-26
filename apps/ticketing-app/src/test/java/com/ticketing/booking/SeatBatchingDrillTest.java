package com.ticketing.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P1-T4 4d break-it drill (SPEC: "insert 10,000 seats with default settings and time it; enable
 * hibernate.jdbc.batch_size and order_inserts and compare; record both numbers").
 *
 * <p>Skipped in the normal build. Run it twice with -Ddrill=true: once with the batching settings
 * switched OFF from the command line, once with the defaults of application.yml (ON). It prints one
 * DRILL line per run: time and how many JDBC statements Hibernate prepared.
 */
@EnabledIfSystemProperty(named = "drill", matches = "true")
class SeatBatchingDrillTest extends PostgresIntegrationTest {

  /** 100 rows x 100 seats = 10,000 seats. */
  private static final List<SeatBlock> TEN_THOUSAND =
      List.of(new SeatBlock("Arena", 100, 100, 150_000));

  /** A small first run, so JIT, pool and Hibernate warm-up do not count against the timing. */
  private static final List<SeatBlock> WARM_UP = List.of(new SeatBlock("Warm-up", 10, 10, 100));

  @Autowired SeatInventory seatInventory;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired JdbcTemplate jdbc;
  @Autowired Environment env;

  @Test
  void should_createTenThousandSeats_and_reportTimeAndStatements() {
    TransactionTemplate tx = new TransactionTemplate(transactionManager);
    tx.execute(status -> seatInventory.generateSeats(UUID.randomUUID(), WARM_UP));

    Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    stats.setStatisticsEnabled(true);
    stats.clear();
    UUID showId = UUID.randomUUID();

    long started = System.nanoTime();
    Integer created = tx.execute(status -> seatInventory.generateSeats(showId, TEN_THOUSAND));
    long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();

    System.out.printf(
        "%nDRILL seats=%d batch_size=%s order_inserts=%s reWriteBatchedInserts=%s"
            + " time=%d ms statementsPrepared=%d%n%n",
        created,
        env.getProperty("spring.jpa.properties.hibernate.jdbc.batch_size", "(none)"),
        env.getProperty("spring.jpa.properties.hibernate.order_inserts", "(none)"),
        env.getProperty(
            "spring.datasource.hikari.data-source-properties.reWriteBatchedInserts", "(none)"),
        millis,
        stats.getPrepareStatementCount());

    assertThat(created).isEqualTo(10_000);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM show_seats WHERE show_id = ?", Integer.class, showId))
        .isEqualTo(10_000);
  }
}
