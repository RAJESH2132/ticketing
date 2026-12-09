package com.ticketing.identity.internal.api;

/**
 * Body of a successful login: {"accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 900}.
 */
public record LoginResponse(String accessToken, String tokenType, long expiresIn) {}
