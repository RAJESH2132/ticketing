package com.ticketing.catalog.internal.application;

import java.util.List;

/** {"items": [...], "nextCursor": "..."}: SPEC 7.2. nextCursor null = last page. */
public record EventListPage(List<EventListItem> items, String nextCursor) {}
