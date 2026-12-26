# ADR-012: Show creation rules; listing shows moves to P1-T5

- **Status:** Accepted
- **Date:** 2026-12-22
- **Task:** P1-T4 part 4c (Catalog write side)

## Context

SPEC 6 lists `GET, POST /events/{id}/shows` ("public / owner"; "creating a show generates seats").
SPEC P1-T4 is the **write** side: create a show and all its seats in one transaction, 5,000 seats
well under a second. SPEC P1-T5 is the **read** side (listing, filters, cursor pagination, N+1).
SPEC does not spell out the validation rules for a show, its prices, or who may list shows of a
DRAFT event.

Learner's choice (2026-12-22): "go with recommendations" (industry standard).

## Decision

1. **Scope.** P1-T4 builds only `POST /api/v1/events/{id}/shows`. `GET /api/v1/events/{id}/shows`
   moves to P1-T5, together with the rule "who may see shows of a DRAFT event".
   The 201 response carries `Location: /api/v1/shows/{id}`, the show's canonical address
   (its read endpoints arrive in P1-T5/P1-T6).
2. **Who.** Owner of the event or ADMIN (`@PreAuthorize` ORGANIZER or ADMIN → 403; not the owner
   → 404, ADR-008). Event CANCELLED → 409 `EVENT_STATE_INVALID`. DRAFT and PUBLISHED events accept
   shows.
3. **Times** (UTC instants): `startsAt` in the future; `endsAt` after `startsAt`; `salesOpenAt`
   not after `startsAt`. Else 400 `VALIDATION_FAILED`.
4. **Prices.** Exactly one price per tier used by the venue's sections: missing tier, unused
   tier or a tier twice → 400 `VALIDATION_FAILED`. `priceMinor > 0` (minor units, never floats).
   One currency per show, three capital letters (ISO 4217 shape).
5. **Venue.** Unknown `venueId` in the body → 400 `VENUE_NOT_FOUND` (the URL's event exists, so
   404 would point at the wrong thing).
6. **Status.** A new show is always `SCHEDULED`; `ON_SALE` comes with booking (P1-T7).
7. **Response.** 201 with the show, its prices, the venue time zone and `seatCount`, not the seats.
8. **Batching** is switched on in `application.yml`: `hibernate.jdbc.batch_size: 50`,
   `hibernate.order_inserts: true`, and the Postgres driver property
   `reWriteBatchedInserts=true` as a Hikari data-source property (works with any JDBC URL,
   including the Testcontainers one). Part 4d's drill turns them off to measure the default.

## Alternatives considered

| Option | Why not |
| --- | --- |
| Build GET shows now with "PUBLISHED only" | the DRAFT-visibility rule and pagination belong to the read side; doing it twice |
| 404 for unknown venue | the request URL is valid; the problem is a value in the body |
| Allow extra tiers / free (0) prices | silent surprises; free tickets can be added later as an explicit rule |

## Consequences

- P1-T5 must add `GET /events/{id}/shows` and decide DRAFT visibility.
- Batch settings apply to every write in the app; the 4d drill records their effect.
