package com.ticketing.catalog.internal.infra;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.query.NativeQuery;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.stereotype.Repository;

/**
 * The public event list as ONE native SQL statement (ADR-015). Built from only the filters that are
 * present. Only fixed SQL text is appended; every user value travels as a bound :parameter, so
 * there is no SQL injection. Run through Hibernate so that Statistics counts it (the tests do).
 */
@Repository
public class EventListRepository {
  private static final String RANK =
      "ts_rank(e.search_vector, websearch_to_tsquery('english', :q))";

  private final EntityManager entityManager;

  EventListRepository(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @SuppressWarnings("unchecked")
  public List<EventListRow> find(EventListCriteria criteria) {
    Map<String, Object> params = new LinkedHashMap<>();
    String relevance = criteria.q() == null ? "CAST(0 AS real)" : RANK;

    StringBuilder sql = new StringBuilder();
    sql.append("SELECT e.id AS event_id, e.title, e.category,")
        .append(" ns.show_id, ns.starts_at, ns.venue_name, ns.city, ns.timezone,")
        .append(" ")
        .append(relevance)
        .append(" AS relevance")
        .append(" FROM events e")
        // for EACH event: its soonest show that matches the show filters (or no row at all)
        .append(" CROSS JOIN LATERAL (")
        .append("   SELECT s.id AS show_id, s.starts_at, v.name AS venue_name, v.city, v.timezone")
        .append("   FROM shows s JOIN venues v ON v.id = s.venue_id")
        .append("   WHERE s.event_id = e.id")
        .append("   AND s.status IN ('SCHEDULED', 'ON_SALE')")
        .append("   AND s.starts_at >= :from");
    params.put("from", criteria.from());
    if (criteria.to() != null) {
      sql.append(" AND s.starts_at < :to");
      params.put("to", criteria.to());
    }
    if (criteria.city() != null) {
      sql.append(" AND v.city = :city");
      params.put("city", criteria.city());
    }
    sql.append("   ORDER BY s.starts_at, s.id LIMIT 1")
        .append(" ) ns")
        .append(" WHERE e.status = 'PUBLISHED'");
    if (criteria.category() != null) {
      sql.append(" AND e.category = :category");
      params.put("category", criteria.category().name());
    }
    if (criteria.q() != null) {
      sql.append(" AND e.search_vector @@ websearch_to_tsquery('english', :q)");
      params.put("q", criteria.q());
    }
    if (criteria.afterId() != null) { // keyset: continue strictly after the last row we sent
      if (criteria.byRelevance()) {
        sql.append(" AND (")
            .append(RANK)
            .append(" < :afterRank")
            .append(" OR (")
            .append(RANK)
            .append(" = :afterRank AND e.id > :afterId))");
        params.put("afterRank", criteria.afterRank());
      } else {
        sql.append(" AND (ns.starts_at, e.id) > (:afterStartsAt, :afterId)");
        params.put("afterStartsAt", criteria.afterStartsAt());
      }
      params.put("afterId", criteria.afterId());
    }
    sql.append(
        criteria.byRelevance() ? " ORDER BY relevance DESC, e.id" : " ORDER BY ns.starts_at, e.id");
    sql.append(" LIMIT :fetchSize");
    params.put("fetchSize", criteria.fetchSize());

    NativeQuery<Tuple> query =
        entityManager.createNativeQuery(sql.toString(), Tuple.class).unwrap(NativeQuery.class);
    query
        .addScalar("event_id", StandardBasicTypes.UUID)
        .addScalar("title", StandardBasicTypes.STRING)
        .addScalar("category", StandardBasicTypes.STRING)
        .addScalar("show_id", StandardBasicTypes.UUID)
        .addScalar("starts_at", StandardBasicTypes.INSTANT)
        .addScalar("venue_name", StandardBasicTypes.STRING)
        .addScalar("city", StandardBasicTypes.STRING)
        .addScalar("timezone", StandardBasicTypes.STRING)
        .addScalar("relevance", StandardBasicTypes.FLOAT);
    params.forEach(query::setParameter);

    return query.getResultList().stream().map(EventListRepository::toRow).toList();
  }

  /** Reads each column by its SQL alias, with the type given in addScalar. */
  private static EventListRow toRow(Tuple row) {
    return new EventListRow(
        row.get("event_id", UUID.class),
        row.get("title", String.class),
        row.get("category", String.class),
        row.get("show_id", UUID.class),
        row.get("starts_at", Instant.class),
        row.get("venue_name", String.class),
        row.get("city", String.class),
        row.get("timezone", String.class),
        row.get("relevance", Float.class));
  }
}
