# ADR-017: Seat map read: module ownership, show-level seat-map version, covering index

- **Status:** Accepted
- **Date:** 2026-12-28
- **Task:** P1-T6 (Seat map)

## Context

SPEC P1-T6: `GET /shows/{id}/seats` returns seats grouped by section and row with status and price,
"via a covering-index projection; ETag from a show-level version". Accept: a 5,000-seat show
returns in one query. SPEC 5.2 suggests a covering index on `show_seats` for the seat map.

Open points:
- where the "show-level version" lives (`shows.version` belongs to the catalog module and guards
  edits of the show itself; seats belong to the booking module, ADR-009);
- which module serves the endpoint (the catalog already depends on booking through `SeatInventory`;
  booking must not depend back on catalog, or the modules form a cycle that the Phase 3 Spring
  Modulith verification rejects);
- who may see the seat map of a show of a DRAFT event;
- the order of row labels (`A..Z, AA..`) as text.

Learner's choice (2026-12-28): "go with recommendations".

## Decision

1. **Seat-map version table, owned by booking:** `show_seat_maps (show_id PK, version, created_at,
   updated_at)`. One row per show, inserted by `SeatInventory.generateSeats` in the same
   transaction as the seats (version 0). Every later change to any seat of that show (P1-T7 hold,
   book, release, expire) runs `version = version + 1` **in the same transaction**. Migration V11
   back-fills a row for every show that already has seats.
2. **Module direction stays catalog → booking.** The controller lives in the catalog module (it
   owns shows and the visibility rule). Booking exposes a public read facade `SeatMapReader`
   (`currentVersion(showId)` and `read(showId)`) with public records, next to `SeatInventory`.
   Booking never imports catalog. (This replaces the first idea of putting the endpoint in
   booking: that would make booking ask catalog about visibility and create a cycle.)
3. **Visibility:** the show's event must be visible to the caller, same rule as ADR-013/016
   (PUBLISHED or CANCELLED: anyone; DRAFT: owner or ADMIN). Otherwise, or for an unknown show id,
   **404** `NOT_FOUND`. Shows of every status are served (a cancelled show still has a map).
4. **ETag:** strong `"<version>"` from `show_seat_maps`, as ADR-011/013. Order per request:
   (1) show + event visibility, (2) read the version, (3) if `If-None-Match` matches → **304**, no
   seat query; else (4) **one** seat query and 200 with `ETag`. The version is read *before* the
   seats, so a race can only give newer seats with an older ETag (client refetches), never old
   seats with a newer ETag. Statements: 3 on 200, 2 on 304, constant for any seat count (asserted).
5. **Query:** one DTO projection selecting `section_name, row_label, seat_number, status,
   price_minor` for the show, ordered by `section_name, length(row_label), row_label,
   seat_number`. Grouping section → row → seat is a single pass in Java over the sorted rows.
   Seat ids are included so P1-T7 can book by id.
6. **Covering index:** `ix_show_seats_map ON show_seats (show_id, section_name, row_label,
   seat_number) INCLUDE (id, status, price_minor)`, kept only if `EXPLAIN (ANALYZE, BUFFERS)` on a
   5,000-seat show shows an Index Only Scan with fewer buffers than without it (evidence in the
   `seat-map-query` card). The existing unique constraint stays: it guards correctness.
7. **Show without a map row** (catalog-only seed data, ADR-016 point 8): 200 with no sections and
   ETag `"0"`.

## Alternatives considered

| Option | Why not |
| --- | --- |
| Reuse `shows.version` | belongs to catalog; booking would write another module's table; edits of the show and seat changes would share one counter |
| `sum(show_seats.version)` per request | no extra write, but reads all 5,000 index entries on every request, even for a 304 |
| ETag = hash of the response body | the big query always runs; 304 saves bytes only |
| Endpoint in booking, asking catalog for visibility | booking → catalog plus catalog → booking is a module cycle |
| One query per section or row | N+1; sections taken at different moments disagree |
| Sort `row_label` as plain text | `AA` would sort between `A` and `B` |

## Consequences

- P1-T7 must bump `show_seat_maps.version` in every seat-changing transaction; a test there checks
  that the ETag changes after a booking.
- On a very hot show the version row is updated by every seat change; those transactions already
  lock seat rows, so the extra row lock is acceptable now and is revisited in the P1-T7 ladder.
- The seat map becomes the first cross-module read facade; its records are a public contract.
- Phase 2 caches the map for 5 s (SPEC P2-T1); the version also makes a good cache key.
