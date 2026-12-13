package com.ticketing.identity.internal.api;

import java.util.List;

/** {"items": [...]}: an object, not a bare array, so fields can be added later. */
public record SessionsResponse(List<SessionResponse> items) {}
