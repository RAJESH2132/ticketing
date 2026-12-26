package com.ticketing.catalog.internal.api;

import com.ticketing.catalog.internal.application.VenueView;
import java.util.List;

/** {"items": [...], "nextCursor": null}: SPEC 7.2 shape; null = no further page (ADR-010). */
public record VenuePageResponse(List<VenueView> items, String nextCursor) {}
