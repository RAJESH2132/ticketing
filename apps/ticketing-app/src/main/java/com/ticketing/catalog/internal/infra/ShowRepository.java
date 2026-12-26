package com.ticketing.catalog.internal.infra;

import com.ticketing.catalog.internal.domain.Show;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShowRepository extends JpaRepository<Show, UUID> {}
