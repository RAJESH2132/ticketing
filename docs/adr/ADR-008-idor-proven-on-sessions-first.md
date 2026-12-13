# ADR-008: Ownership and IDOR proven on "my sessions" in P1-T3; events and bookings join later

- **Status:** Accepted
- **Date:** 2026-12-13
- **Task:** P1-T3 (Authorization)

## Context

SPEC P1-T3 asks for "a parameterized role-by-endpoint matrix test; IDOR attempts on bookings and
events". In the SPEC order, events are built in P1-T4 and bookings in P1-T7, so at P1-T3 there is
no event or booking endpoint to attack. The SPEC also forbids fake implementations (0.3).

The ownership pattern (load by id **and** owner, otherwise 404) must still be built and proven in
P1-T3, because that is where it is taught and where the role matrix is created.

## Decision

1. In P1-T3, prove ownership and IDOR on a real, user-owned resource that already exists: the
   user's **login sessions** (refresh-token families from P1-T1, ADR-005).
   - `GET /api/v1/users/me/sessions`: list my sessions.
   - `DELETE /api/v1/users/me/sessions/{id}`: log out one of my sessions; someone else's id → 404.
2. P1-T3 creates the **role-by-endpoint matrix test** (anonymous / USER / ORGANIZER / ADMIN ×
   endpoints → 401 / 403 / 2xx) with the endpoints that exist then.
3. **P1-T4** adds its event endpoints to the same matrix plus IDOR tests (organizer A edits
   organizer B's event → 404). **P1-T7** does the same for bookings (user A reads or cancels user
   B's booking → 404). Each task is not done until it has done so.

## Alternatives considered

| Option | Why not |
| --- | --- |
| RBAC only in P1-T3; all ownership work moves to P1-T4/P1-T7 | The ownership pattern would stay untested for weeks, and P1-T3's "404 for others' resources" would be unmet. |
| Minimal placeholder events/bookings just for the tests | A fake implementation (SPEC 0.3); it would be rewritten in P1-T4/P1-T7. |

## Consequences

- "My sessions" is a small feature beyond the SPEC API catalog; approved by the learner on
  2026-12-13 as the IDOR vehicle. It is useful anyway ("log out my other devices").
- P1-T4 and P1-T7 inherit an extra acceptance line: their endpoints in the role matrix plus IDOR
  tests.
