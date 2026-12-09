package com.ticketing.identity.internal.api;

import java.util.UUID;

public record RegisterResponse(UUID id, String email, String displayName) {}
