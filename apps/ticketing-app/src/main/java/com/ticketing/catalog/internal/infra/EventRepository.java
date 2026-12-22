package com.ticketing.catalog.internal.infra;

import com.ticketing.catalog.internal.domain.Event;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventRepository extends JpaRepository<Event, UUID> {}
