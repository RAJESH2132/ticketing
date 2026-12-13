package com.ticketing.identity.internal.api;

import com.ticketing.identity.internal.domain.Role;
import jakarta.validation.constraints.NotNull;

public record GrantRoleRequest(@NotNull Role role) {}
