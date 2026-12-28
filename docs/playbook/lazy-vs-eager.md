# Lazy vs Eager Loading

## 1. What and Why

- **What:** when Hibernate loads an entity, each association (a related entity or a collection)
  is either loaded **eagerly** (right away, in the same or an extra query) or **lazily** (a
  placeholder, a "proxy", that runs a query the first time code touches it).
- **Defaults (JPA):** `@ManyToOne` and `@OneToOne` are **EAGER**; `@OneToMany`, `@ManyToMany` and
  `@ElementCollection` are **LAZY**. SPEC 7.8: **all associations LAZY**, so every load is a choice
  made in the query, not hidden in the mapping.
- **Why it exists here:** a `Venue` has `sections`; a `Show` has `prices`. A list of 50 venues
  must not silently load 100 sections just because the mapping said "eager", and a single venue
  page must still be able to get its sections when it needs them.
- **Open Session in View (OSIV)** is **off** (`spring.jpa.open-in-view: false`). With OSIV on,
  the database session stays open until the HTTP response is written, so a controller or JSON
  serializer can trigger lazy queries far from the service: invisible N+1s and long-held
  connections. Off means: everything a response needs is loaded inside the service transaction.
- **Production failure it prevents:** an EAGER `@ManyToOne` on a hot list endpoint loads a whole
  graph per row; or, with OSIV on, Jackson walks lazy collections while serializing and fires
  hundreds of queries per request, holding a pooled connection the whole time until the pool is
  empty and every request waits.

## 2. Minimal How

- Make laziness visible in the mapping (`Venue`):

  ```java
  @OneToMany(mappedBy = "venue", cascade = CascadeType.ALL, orphanRemoval = true,
      fetch = FetchType.LAZY) // the default for @OneToMany; written to make it visible
  private List<VenueSection> sections = new ArrayList<>();
  ```

  and on the child side override the EAGER default (`VenueSection`):

  ```java
  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  private Venue venue;
  ```

- Across aggregates and modules: **no association at all**, just an id (`Show.eventId`,
  `Show.venueId`, `ShowSeat.showId`, `Event.organizerId`). Nothing to load by accident.
- Decide what to load **per use case, in the query**:
  - one venue with its sections: `left join fetch v.sections`;
  - a list for the API: a **DTO projection** (5b `EventListRepository`, 5c `ShowRepository`), no
    entities at all;
  - safety net: `spring.jpa.properties.hibernate.default_batch_fetch_size: 50` (ADR-015).
- `application.yml`: `spring.jpa.open-in-view: false`.

## 3. How It Breaks

| Failure | What you see |
| --- | --- |
| Lazy collection touched **after** the transaction (OSIV off) | `LazyInitializationException: Cannot lazily initialize collection of role '…Venue.sections' … (no session)` (drill, 5b) |
| Lazy collection touched in a loop inside the transaction | N+1: 1 + N statements (drill: 51 for 50 venues), see n-plus-one card |
| EAGER association on a list | every row drags its relations; `join` or extra selects you never asked for; slow lists, big memory |
| OSIV on | lazy loads in controllers/Jackson; queries in the "view" layer; connection held for the whole request (Spring logs a warning at startup when OSIV is on by default) |
| Entity returned from a controller | Jackson serializes getters → touches lazy fields → exception or N+1; also leaks internals (SPEC 0.6 forbids it) |

## 4. How To Handle

| Failure | Fix | Proof |
| --- | --- | --- |
| `LazyInitializationException` | load what you need **inside** the `@Transactional` service method (fetch join or projection); never "fix" it by turning OSIV or EAGER on | drill test 2 shows the exception; 5b/5c endpoints map to records inside the transaction |
| N+1 in a loop | fetch join, DTO projection, or batch `IN (…)` query | `EventListIntegrationTest` (1 statement), `EventShowsIntegrationTest` (3 statements) for 5, 20, 50 rows |
| EAGER by default on `@ManyToOne` | write `fetch = FetchType.LAZY` explicitly | `VenueSection.venue` |
| Entities in responses | controllers return records (`EventView`, `EventListItem`, `EventShowItem`) | ArchUnit/module rules + code review; 10.9 fix removed a stray `domain.Venue` import |

## 5. How To Check

- `spring.jpa.open-in-view` in `application.yml` must be `false`.
- Find every association: `grep -rn "ManyToOne\|OneToOne\|OneToMany\|ElementCollection" src/main`
  and check each `fetch =`.
- Count statements around a call with `QueryCounter.count(emf, () -> …)` (test helper).
- Run the drill: `./mvnw -pl apps/ticketing-app test -Dtest=VenueNPlusOneDrillTest -Ddrill=true`.

### 5a. Evidence (2026-12-26)

Drill test `VenueNPlusOneDrillTest.should_throwLazyInitializationException_when_sectionsAreTouchedAfterTheTransaction` (learner's run):

```
DRILL LazyInitializationException: Cannot lazily initialize collection of role
  'com.ticketing.catalog.internal.domain.Venue.sections' with key '34494a4c-…' (no session)
```

### 5b. Break-it drills

1. **Touch a lazy collection after the transaction** (2026-12-26): load a venue inside
   `TransactionTemplate`, return it, call `getSections().size()` outside. Prediction: exception.
   Actual: `LazyInitializationException … (no session)`. Cause: the proxy needs the session that
   loaded it; the session closed with the transaction (OSIV off). Not "fixed": it is the expected
   behaviour; the right fix is loading inside the service (section 4).

## 6. Trade-offs

| Option | Good | Costs |
| --- | --- | --- |
| EAGER mapping | never a `LazyInitializationException` | loads data on every use case, even when not needed; can't be turned off per query |
| LAZY + fetch join per query | load exactly what this use case needs, 1 query | one query method per shape; a collection fetch join can't be paginated in SQL |
| LAZY + DTO projection | only the needed columns; no entities, no dirty checking; constant queries | read-only; one record per screen |
| LAZY + batch fetching | a forgotten loop costs 1 + ⌈N/50⌉, not 1 + N | still grows with N; a safety net, not a design |
| OSIV on | "it just works" in demos | hidden queries outside the service, connections held during rendering; off in this project |

## 7. Interview Line

**30 seconds:** "Every association in my project is lazy, so nothing loads unless the query for
that use case asks for it. Open Session in View is off, so lazy loading can't happen silently in
the controller or during JSON rendering. I proved the consequence on purpose: touching a venue's
sections after the transaction throws LazyInitializationException. The fix is never to switch to
eager, it's to load the right shape inside the service: a fetch join or a DTO projection."

**3 minutes:**
1. **Defaults:** JPA makes to-one associations eager and collections lazy; I make everything lazy
   and between aggregates I store only ids, so there's no association to load by accident.
2. **OSIV off:** the session closes with the service transaction; a lazy proxy touched later throws
   `LazyInitializationException`, which I reproduced in a drill.
3. **Per-use-case loading:** single venue with sections → fetch join; API lists → DTO projections
   (one native query for the event list, a JPQL constructor projection for shows).
4. **Safety net:** `default_batch_fetch_size: 50` turns a forgotten N+1 into 1 + ⌈N/50⌉.
5. **At scale:** I'd add a query-count assertion to every list test (I did, with a `QueryCounter`
   helper) so a lazy load sneaking into a loop fails the build instead of production.
