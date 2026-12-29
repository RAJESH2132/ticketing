package com.ticketing.catalog.internal.api;

import com.ticketing.booking.SeatMap;
import com.ticketing.catalog.internal.application.SeatMapQueryService;
import com.ticketing.catalog.internal.application.SeatMapResult;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

/** The public seat map of a show (SPEC P1-T6, ADR-017). Anonymous allowed; DRAFT events → 404. */
@RestController
@RequestMapping("/api/v1/shows")
class SeatMapController {
  private final SeatMapQueryService seatMapQueryService;

  SeatMapController(SeatMapQueryService seatMapQueryService) {
    this.seatMapQueryService = seatMapQueryService;
  }

  @GetMapping("/{id}/seats")
  ResponseEntity<SeatMap> seats(
      @PathVariable UUID id, Authentication authentication, WebRequest request) {
    SeatMapResult result =
        seatMapQueryService.get(
            id,
            Callers.ofNullable(authentication),
            version -> request.checkNotModified(etag(version))); // compares with If-None-Match
    if (result.notModified()) {
      return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag(result.version())).build();
    }
    return ResponseEntity.ok().eTag(etag(result.version())).body(result.map());
  }

  /** Strong ETag, as ADR-011/013: the version in double quotes, e.g. "3". */
  private static String etag(long version) {
    return "\"" + version + "\"";
  }
}
