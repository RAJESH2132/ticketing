package com.ticketing.catalog.internal.application;

import com.ticketing.booking.SeatMap;

/** The seat map's version (the ETag) and the map itself; map is null when "not modified". */
public record SeatMapResult(long version, SeatMap map) {

  public boolean notModified() {
    return map == null;
  }
}
