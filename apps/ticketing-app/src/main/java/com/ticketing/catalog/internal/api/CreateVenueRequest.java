package com.ticketing.catalog.internal.api;

import com.ticketing.catalog.internal.application.CreateVenueCommand;
import com.ticketing.catalog.internal.domain.PriceTier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.ZoneId;
import java.util.List;

/**
 * JSON body of POST /api/v1/venues. No id field on purpose: ids are made by the server, so a
 * client's "id" is ignored (mass assignment, SPEC 7.4). Sizes match the V6 column lengths.
 */
public record CreateVenueRequest(
    @NotBlank @Size(max = 200) String name,
    @NotBlank @Size(max = 100) String city,
    @NotBlank @Size(max = 300) String address,
    @NotBlank @ValidTimezone String timezone,
    @NotEmpty @UniqueSectionNames List<@Valid SectionRequest> sections) {

  public record SectionRequest(
      @NotBlank @Size(max = 100) String name,
      @Positive int rowCount,
      @Positive int seatsPerRow,
      @NotNull PriceTier priceTier) {}

  /** Web shape → use-case shape. Called only after validation passed. */
  CreateVenueCommand toCommand() {
    List<CreateVenueCommand.Section> commandSections =
        sections.stream()
            .map(s ->
                new CreateVenueCommand.Section(
                    s.name(), s.rowCount(), s.seatsPerRow(), s.priceTier()))
            .toList();
    return new CreateVenueCommand(name, city, address, ZoneId.of(timezone), commandSections);
  }
}
