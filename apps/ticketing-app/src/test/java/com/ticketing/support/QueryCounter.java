package com.ticketing.support;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;

/**
 * Counts the SQL statements Hibernate prepares while an action runs (SPEC 7.8, ADR-014, ADR-016).
 * Statistics are global to the SessionFactory, so a request served on another thread is counted
 * too. Only count around the one call under test: logins and setup inserts would add to it.
 *
 * <pre>
 * Counted&lt;HttpResponse&lt;String&gt;&gt; page = QueryCounter.count(emf, () -&gt; list("limit=5"));
 * assertThat(page.statements()).isEqualTo(1);
 * </pre>
 */
public final class QueryCounter {

  private QueryCounter() {}

  /** Like Callable, but named for what it is here. */
  @FunctionalInterface
  public interface Action<T> {
    T run() throws Exception;
  }

  /** The action's own result plus how many statements it caused. */
  public record Counted<T>(T result, long statements) {}

  public static <T> Counted<T> count(EntityManagerFactory entityManagerFactory, Action<T> action)
      throws Exception {
    Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    stats.setStatisticsEnabled(true);
    stats.clear();
    try {
      T result = action.run();
      return new Counted<>(result, stats.getPrepareStatementCount());
    } finally {
      stats.setStatisticsEnabled(false);
    }
  }
}
