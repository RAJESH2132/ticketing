package com.ticketing.catalog.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * P1-T4 4c: the rules of a show as plain Java (ADR-012): times in the right order and in the
 * future, one price per tier, prices above zero, one currency. Tier coverage against the VENUE is
 * checked by the service, because the show does not know the venue's sections.
 */
class ShowTest {

  private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final Instant STARTS = Instant.parse("2027-01-20T13:30:00Z");
  private static final Instant ENDS = STARTS.plus(Duration.ofHours(3));
  private static final Instant SALES_OPEN = Instant.parse("2027-01-01T04:30:00Z");
  private static final UUID EVENT = UUID.randomUUID();
  private static final UUID VENUE = UUID.randomUUID();

  private static final ShowPrice STANDARD = new ShowPrice(PriceTier.STANDARD, 150_000, "INR");
  private static final ShowPrice VIP = new ShowPrice(PriceTier.VIP, 900_000, "INR");

  private static Show schedule(
      Instant startsAt, Instant endsAt, Instant salesOpenAt, List<ShowPrice> prices) {
    return Show.schedule(EVENT, VENUE, startsAt, endsAt, salesOpenAt, prices, CLOCK);
  }

  // ---------- happy path ----------

  @Test
  void should_createScheduledShow_when_everythingIsValid() {
    Show show = schedule(STARTS, ENDS, SALES_OPEN, List.of(STANDARD, VIP));

    assertThat(show.getId()).isNotNull(); // made in Java → JDBC batching possible
    assertThat(show.getEventId()).isEqualTo(EVENT);
    assertThat(show.getVenueId()).isEqualTo(VENUE);
    assertThat(show.getStartsAt()).isEqualTo(STARTS);
    assertThat(show.getEndsAt()).isEqualTo(ENDS);
    assertThat(show.getSalesOpenAt()).isEqualTo(SALES_OPEN);
    assertThat(show.getStatus()).isEqualTo(ShowStatus.SCHEDULED);
    assertThat(show.getPrices()).containsExactlyInAnyOrder(STANDARD, VIP);
    assertThat(show.pricedTiers()).containsExactlyInAnyOrder(PriceTier.STANDARD, PriceTier.VIP);
    assertThat(show.priceOf(PriceTier.VIP)).isEqualTo(900_000);
  }

  @Test
  void should_acceptShow_when_salesOpenExactlyAtStart() {
    assertThatCode(() -> schedule(STARTS, ENDS, STARTS, List.of(STANDARD)))
        .doesNotThrowAnyException();
  }

  @Test
  void should_notLetCallersChangePrices_when_theyGetThePriceList() {
    Show show = schedule(STARTS, ENDS, SALES_OPEN, List.of(STANDARD));

    assertThatThrownBy(() -> show.getPrices().add(VIP))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void should_refuseLookup_when_tierHasNoPrice() {
    Show show = schedule(STARTS, ENDS, SALES_OPEN, List.of(STANDARD));

    assertThatThrownBy(() -> show.priceOf(PriceTier.VIP))
        .isInstanceOf(IllegalArgumentException.class);
  }

  // ---------- times ----------

  @Test
  void should_reject_when_showStartsInThePast() {
    Instant yesterday = NOW.minus(Duration.ofDays(1));

    assertThatThrownBy(() ->
            schedule(yesterday, yesterday.plus(Duration.ofHours(2)), yesterday, List.of(STANDARD)))
        .isInstanceOf(InvalidShowException.class)
        .hasMessageContaining("future");
  }

  @Test
  void should_reject_when_showStartsExactlyNow() {
    assertThatThrownBy(() -> schedule(NOW, NOW.plus(Duration.ofHours(2)), NOW, List.of(STANDARD)))
        .isInstanceOf(InvalidShowException.class);
  }

  @Test
  void should_reject_when_showEndsBeforeItStarts() {
    assertThatThrownBy(() ->
            schedule(STARTS, STARTS.minus(Duration.ofHours(1)), SALES_OPEN, List.of(STANDARD)))
        .isInstanceOf(InvalidShowException.class);
  }

  @Test
  void should_reject_when_showEndsExactlyWhenItStarts() {
    assertThatThrownBy(() -> schedule(STARTS, STARTS, SALES_OPEN, List.of(STANDARD)))
        .isInstanceOf(InvalidShowException.class);
  }

  @Test
  void should_reject_when_salesOpenAfterTheShowStarts() {
    assertThatThrownBy(
            () -> schedule(STARTS, ENDS, STARTS.plus(Duration.ofMinutes(1)), List.of(STANDARD)))
        .isInstanceOf(InvalidShowException.class);
  }

  // ---------- prices ----------

  @Test
  void should_reject_when_noPricesAreGiven() {
    assertThatThrownBy(() -> schedule(STARTS, ENDS, SALES_OPEN, List.of()))
        .isInstanceOf(InvalidShowException.class);
  }

  @Test
  void should_reject_when_sameTierIsPricedTwice() {
    ShowPrice standardAgain = new ShowPrice(PriceTier.STANDARD, 200_000, "INR");

    assertThatThrownBy(() -> schedule(STARTS, ENDS, SALES_OPEN, List.of(STANDARD, standardAgain)))
        .isInstanceOf(InvalidShowException.class)
        .hasMessageContaining("STANDARD");
  }

  @Test
  void should_reject_when_priceIsZeroOrNegative() {
    ShowPrice free = new ShowPrice(PriceTier.STANDARD, 0, "INR");
    ShowPrice negative = new ShowPrice(PriceTier.STANDARD, -1, "INR");

    assertThatThrownBy(() -> schedule(STARTS, ENDS, SALES_OPEN, List.of(free)))
        .isInstanceOf(InvalidShowException.class);
    assertThatThrownBy(() -> schedule(STARTS, ENDS, SALES_OPEN, List.of(negative)))
        .isInstanceOf(InvalidShowException.class);
  }

  @Test
  void should_reject_when_pricesUseDifferentCurrencies() {
    ShowPrice dollars = new ShowPrice(PriceTier.VIP, 9_000, "USD");

    assertThatThrownBy(() -> schedule(STARTS, ENDS, SALES_OPEN, List.of(STANDARD, dollars)))
        .isInstanceOf(InvalidShowException.class)
        .hasMessageContaining("currency");
  }

  @Test
  void should_reject_when_currencyIsNotThreeCapitalLetters() {
    ShowPrice lowercase = new ShowPrice(PriceTier.STANDARD, 150_000, "inr");
    ShowPrice tooLong = new ShowPrice(PriceTier.STANDARD, 150_000, "RUPEE");

    assertThatThrownBy(() -> schedule(STARTS, ENDS, SALES_OPEN, List.of(lowercase)))
        .isInstanceOf(InvalidShowException.class);
    assertThatThrownBy(() -> schedule(STARTS, ENDS, SALES_OPEN, List.of(tooLong)))
        .isInstanceOf(InvalidShowException.class);
  }
}
