package com.ticketing.catalog.internal.infra;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.catalog.internal.domain.PriceTier;
import com.ticketing.catalog.internal.domain.Venue;
import com.ticketing.support.PostgresIntegrationTest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.LazyInitializationException;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P1-T5 5b break-it drill (SPEC: "implement the list with entities and lazy loading to cause N+1
 * and capture the query count; trigger LazyInitializationException deliberately").
 *
 * <p>Uses the one real lazy association we have: Venue.sections. For N = 5, 20, 50 venues it loads
 * the venues, then touches each venue's sections, and prints how many SQL statements that took:
 *
 * <ul>
 *   <li>naive: findAllById, then lazy loading per venue (the N+1)
 *   <li>fetch join: one query that loads venues and sections together
 * </ul>
 *
 * Skipped unless -Ddrill=true. Run it a second time with
 * -Dspring.jpa.properties.hibernate.default_batch_fetch_size=50 to see batch fetching.
 */
@EnabledIfSystemProperty(named = "drill", matches = "true")
class VenueNPlusOneDrillTest extends PostgresIntegrationTest {

  private static final Clock CLOCK = Clock.systemUTC();

  @Autowired VenueRepository venues;
  @Autowired EntityManager entityManager;
  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired Environment env;

  @Test
  void should_showQueryCountGrowingWithN_when_sectionsAreLoadedLazily() {
    TransactionTemplate tx = new TransactionTemplate(transactionManager);
    Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    stats.setStatisticsEnabled(true);
    String batchSize =
        env.getProperty("spring.jpa.properties.hibernate.default_batch_fetch_size", "(none)");

    System.out.printf("%nDRILL N+1 default_batch_fetch_size=%s%n", batchSize);
    for (int n : new int[] {5, 20, 50}) {
      List<UUID> ids = createVenues(tx, n);

      // 1. naive: 1 query for the venues, then 1 per venue when its sections are touched
      stats.clear();
      tx.executeWithoutResult(
          status -> venues.findAllById(ids).forEach(venue -> venue.getSections().size()));
      long naive = stats.getPrepareStatementCount();

      // 2. fetch join: venues and their sections in one query
      stats.clear();
      tx.executeWithoutResult(status ->
          entityManager
              .createQuery(
                  "select distinct v from Venue v left join fetch v.sections where v.id in :ids",
                  Venue.class)
              .setParameter("ids", ids)
              .getResultList()
              .forEach(venue -> venue.getSections().size()));
      long fetchJoin = stats.getPrepareStatementCount();

      System.out.printf("DRILL N=%d naive=%d fetchJoin=%d%n", n, naive, fetchJoin);
    }
    System.out.println();
    stats.setStatisticsEnabled(false);
  }

  @Test
  void should_throwLazyInitializationException_when_sectionsAreTouchedAfterTheTransaction() {
    TransactionTemplate tx = new TransactionTemplate(transactionManager);
    List<UUID> ids = createVenues(tx, 1);

    // load INSIDE a transaction, but do not touch the sections there ...
    Venue venue = tx.execute(status -> venues.findById(ids.get(0)).orElseThrow());

    // ... the transaction is over (open-in-view is off): the lazy list cannot be loaded any more
    assertThatThrownBy(() -> venue.getSections().size())
        .isInstanceOf(LazyInitializationException.class)
        .satisfies(
            e -> System.out.printf("%nDRILL LazyInitializationException: %s%n%n", e.getMessage()));
  }

  /** n venues with 2 sections each, committed. */
  private List<UUID> createVenues(TransactionTemplate tx, int n) {
    List<UUID> ids = new ArrayList<>();
    tx.executeWithoutResult(status -> {
      for (int i = 0; i < n; i++) {
        Venue venue =
            Venue.create(
                "Drill Hall " + UUID.randomUUID(),
                "Pune",
                "1 Main Road",
                ZoneId.of("Asia/Kolkata"),
                CLOCK);
        venue.addSection("Stalls", 10, 20, PriceTier.STANDARD, CLOCK);
        venue.addSection("Balcony", 5, 10, PriceTier.PREMIUM, CLOCK);
        entityManager.persist(venue);
        ids.add(venue.getId());
      }
    });
    return ids;
  }
}
