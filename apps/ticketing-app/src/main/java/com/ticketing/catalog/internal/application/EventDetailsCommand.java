package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.EventCategory;

public record EventDetailsCommand(String title, String description, EventCategory category) {}
