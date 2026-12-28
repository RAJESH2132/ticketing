# ADR-013: Public event detail: who sees what, ETag/304, and a generated search vector

- **Status:** Accepted
- **Date:** 2026-12-26
- **Task:** P1-T5 part 5a (Catalog read side)

## Context

SPEC 6: `GET /events/{id}` is **public** with an ETag. SPEC 5.1 gives `events` a generated
`search_vector`; SPEC 5.2 asks for a GIN index on it and an index on `(status, category)`. The spec
does not say whether DRAFT events are visible, or how the ETag is built.

Learner's choice (2026-12-26): "go with recommendations" (industry standard).

## Decision

1. **Visibility.** PUBLISHED and CANCELLED events: anyone (ticket holders must see a
   cancellation). DRAFT: only its owner or an ADMIN; anyone else, including anonymous callers,
   gets **404 NOT_FOUND**, the same answer as a missing id (as in ADR-008).
2. **Optional authentication.** The endpoint is `permitAll`, but a sent bearer token is still
   validated: valid → we know the caller (owner/admin can see their draft); invalid or expired →
   **401**, never silently anonymous.
3. **ETag.** The same strong ETag as for writes (ADR-011): `"<version>"`. `If-None-Match` equal to
   the current ETag → **304 Not Modified**, no body.
4. **Search vector.** A Postgres **generated** column:
   `setweight(to_tsvector('english', title), 'A') || setweight(to_tsvector('english', description), 'B')`,
   `STORED`. Not mapped in the `Event` entity (Java never writes it; `ddl-auto: validate` ignores
   unmapped columns).
5. **Indexes (V10).** GIN on `search_vector`; B-tree on `(status, category)`. EXPLAIN before/after
   with the seed data in part 5c.
6. **No `Cache-Control` yet.** Caching headers belong to the caching work in Phase 2.
7. **Body.** Same fields as the write endpoints: id, organizerId, title, description, category,
   status.

## Alternatives considered

| Option | Why not |
| --- | --- |
| 403 for someone else's draft | confirms that the id exists (enumeration) |
| Hide CANCELLED events | ticket holders lose the place where the cancellation is visible |
| Ignore an invalid token on a public endpoint | a client with an expired token would silently see less (no drafts) and never learn it must refresh |
| Weak ETag or a hash of the body | the version already changes on every write and is free |
| `tsvector` maintained by a trigger or by Java | a generated column cannot drift and needs no code |

## Consequences

- `SecurityConfig` gets `GET /api/v1/events/*` as `permitAll`; the read endpoint needs its own
  controller (the write controller has a class-level `@PreAuthorize`).
- The list (`GET /events`, part 5b) shows PUBLISHED events only; drafts are reached through the
  owner's own tools later.
