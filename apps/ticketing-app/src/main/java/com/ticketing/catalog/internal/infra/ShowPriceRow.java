package com.ticketing.catalog.internal.infra;

import com.ticketing.catalog.internal.domain.PriceTier;
import java.util.UUID;

public record ShowPriceRow(UUID showId, PriceTier tier, long priceMinor, String currency) {}
