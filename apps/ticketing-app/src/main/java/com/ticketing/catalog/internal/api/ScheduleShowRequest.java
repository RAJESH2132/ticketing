package com.ticketing.catalog.internal.api;

import com.ticketing.catalog.internal.application.ScheduleShowCommand;
import com.ticketing.catalog.internal.domain.PriceTier;
import com.ticketing.catalog.internal.domain.ShowPrice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * JSON body of POST /api/v1/events/{eventId}/shows. Shape checks here (missing fields, format);
 * rules that need the clock or the venue live in Show and ShowService. No id or status: the server
 * decides those (SPEC 7.4).
 */
public record ScheduleShowRequest(
    @NotNull UUID venueId,
    @NotNull Instant startsAt,
    @NotNull Instant endsAt,
    @NotNull Instant salesOpenAt,
    @NotEmpty List<@Valid PriceRequest> prices) {

  public record PriceRequest(
      @NotNull PriceTier tier,
      @Positive long priceMinor,
      @NotNull @Pattern(regexp = "[A-Z]{3}") String currency) {}

  ScheduleShowCommand toCommand() {
    List<ShowPrice> showPrices =
        prices.stream().map(p -> new ShowPrice(p.tier(), p.priceMinor(), p.currency())).toList();
    return new ScheduleShowCommand(venueId, startsAt, endsAt, salesOpenAt, showPrices);
  }
}
