# ADR-011: Event updates use HTTP preconditions (412/428) and a state code (409)

- **Status:** Accepted
- **Date:** 2026-12-21
- **Task:** P1-T4 (Catalog write side, part 4b)

## Context

SPEC 6: `PUT /events/{id}` uses "optimistic lock via If-Match"; `/publish` and `/cancel` follow
the event state machine (DRAFT -> PUBLISHED -> CANCELLED). SPEC 7.1 lists `CONFLICT_VERSION` but
not which HTTP status it uses, and has no code for a missing `If-Match` or for an illegal event
state change (only `BOOKING_STATE_INVALID`, for bookings).

## Decision

Learner: "go with the industry standard recommendation" (option A for all three).

| Situation | Status | Code | Standard |
| --- | --- | --- | --- |
| `If-Match` does not match the current version | **412 Precondition Failed** | `CONFLICT_VERSION` | RFC 9110 section 13.1.1 |
| `PUT` without `If-Match` | **428 Precondition Required** | `PRECONDITION_REQUIRED` (new) | RFC 6585 section 3 |
| Two writers pass the check at the same moment; JPA `@Version` rejects the second at commit | **412** | `CONFLICT_VERSION` | same meaning as a failed If-Match |
| Illegal transition (e.g. publish a CANCELLED event) or editing a CANCELLED event | **409 Conflict** | `EVENT_STATE_INVALID` (new) | same style as `BOOKING_STATE_INVALID` |

Details:

- The version is sent as a **strong ETag**: response header `ETag: "3"`; the client sends
  `If-Match: "3"`. Every write that changes the event (update, publish, cancel) raises the version.
- **Order of checks** for `PUT /events/{id}`: role (`@PreAuthorize`, 403) → load by id and owner
  (404 for someone else's or a missing event, ADR-008) → `If-Match` present (428) → matches (412) →
  state allows editing (409) → save.
- Publish and cancel do not require `If-Match` in P1-T4: a state change is checked by the state
  machine, and repeating it gives 409, not a silent overwrite. Revisit if publish gains fields.
- DRAFT and PUBLISHED events may be edited (title, description, category); CANCELLED may not.
- `PRECONDITION_REQUIRED` and `EVENT_STATE_INVALID` are added to the SPEC 7.1 code list by this ADR.

## Alternatives considered

| Option | Why not |
| --- | --- |
| 409 for a stale `If-Match` | Common, but RFC 9110 defines 412 for a failed precondition; 409 is kept for state conflicts, so the client can tell "reload and retry" from "not allowed in this state". |
| Allow `PUT` without `If-Match` | Makes lost updates possible again for any client that forgets the header. |
| 400 `VALIDATION_FAILED` for an illegal transition | The request is well formed; the conflict is with the resource's current state, which is what 409 means. |

## Consequences

- Clients must keep the `ETag` from the last response and send it back on `PUT`.
- `GlobalExceptionHandler` maps Spring's `ObjectOptimisticLockingFailureException` to 412
  `CONFLICT_VERSION`.
- The domain throws its own `IllegalEventStateException`; the application layer translates it to
  the 409 API error, so the domain does not depend on the web layer.
