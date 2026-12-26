package com.ticketing.catalog.internal.infra;

import com.ticketing.catalog.internal.domain.Venue;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface VenueRepository extends JpaRepository<Venue, UUID> {
  @Query(
      """
      select distinct v from Venue v
      left join fetch v.sections
      order by v.name, v.id
      """)
  List<Venue> findAllWithSections();
}
