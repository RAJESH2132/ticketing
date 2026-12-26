# ADR-010: GET /venues uses the page envelope now; a real cursor comes only when venues grow

- **Status:** Accepted
- **Date:** 2026-12-14
- **Task:** P1-T4 (Catalog write side, part 4a)

## Context

SPEC 7.2: lists that can grow use cursor (keyset) pagination with the response
`{items, nextCursor}`. Keyset pagination is the main lesson of P1-T5. In P1-T4 4a we add
`GET /api/v1/venues` (public). Venues are reference data: tens per city, created only by
organizers and admins.

Changing a list's response shape later (from a bare array `[...]` to `{items, nextCursor}`) is a
breaking change for every client. Google's API guidelines (AIP-158) therefore require list methods
to support pagination from the start, and Stripe and GitHub wrap every list response.

## Decision

Option D (learner: "what do you suggest, as per industry standards"):

- `GET /api/v1/venues` returns the SPEC 7.2 envelope now: `{"items": [...], "nextCursor": null}`.
- It returns every venue, ordered by name then id; `nextCursor` is always `null`, which honestly
  means "no further page".
- No `cursor` or `limit` parameter yet.

**Trigger to revisit:** more than a few hundred venues, or a city filter is added. Then switch
to the keyset implementation built in P1-T5 (`(name, id)` cursor); the response shape does not
change, so no client breaks.

## Alternatives considered

| Option | Why not |
| --- | --- |
| A: bare array `[...]` | Adding pagination later breaks every client (AIP-158). |
| B: full keyset pagination now | Teaches P1-T5's main topic inside P1-T4 and doubles part 4a, for a list that is small. |
| C: bare array with a hard cap (e.g. 200) | Silently hides venue 201: a hidden bug. |

## Consequences

- `VenueIntegrationTest` asserts the envelope and `nextCursor: null`.
- The response record `PageResponse<T>(List<T> items, String nextCursor)` is reused by P1-T5.
