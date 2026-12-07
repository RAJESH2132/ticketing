package com.ticketing.identity.internal.api;

import java.util.UUID;

public record MeResponse(UUID id, String email, String displayName) {}
