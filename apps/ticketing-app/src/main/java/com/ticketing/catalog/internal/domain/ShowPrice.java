package com.ticketing.catalog.internal.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

@Embeddable
public record ShowPrice(
    @Enumerated(EnumType.STRING) @Column(name = "price_tier") PriceTier tier,
    @Column(name = "price_minor") long priceMinor,
    @Column(name = "currency") String currency) {}
