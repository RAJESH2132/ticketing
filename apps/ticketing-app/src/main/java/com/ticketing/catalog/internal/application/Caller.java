package com.ticketing.catalog.internal.application;

import java.util.UUID;

public record Caller(UUID userId, boolean admin) {}
