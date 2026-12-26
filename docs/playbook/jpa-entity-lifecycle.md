# JPA Entity Lifecycle

## 1. What and Why

- **What:** every JPA entity is in one of four states, and Hibernate's behaviour depends on it:

  | State | Means | Example in this project |
  | --- | --- | --- |
  | new (transient) | plain Java object; Hibernate does not know it | `Venue.create(...)` before `save` |
  | managed | in the persistence context (a per-transaction map keyed by id); changes are written automatically at flush/commit (**dirty checking**) | an `Event` loaded in `EventService.update`: change the title, no `save` needed |
  | detached | the transaction ended; changes are no longer tracked | an entity kept after the service method returns |
  | removed | delete scheduled; the DELETE runs at flush | a `VenueSection` taken out of `venue.sections` (orphan removal) |

- **Cascade:** "do the same to my children". `cascade = ALL` on `Venue.sections` saves (and
  deletes) the sections together with the venue.
- **Orphan removal:** "a child taken out of the parent's collection is deleted"
  (`venue.removeSection(s)` → DELETE).
- **Bidirectional pitfall:** the **owning side** is the `@ManyToOne` (it holds the foreign key);
  Hibernate ignores the `mappedBy` side when writing. Set only the list side and nothing is
  saved; hence `addSection`/`removeSection` helpers that set both sides.
- **Why it matters here:** the catalog is the first parent-child aggregate in the project
  (venue → sections; show → prices as value objects), and creating a show writes thousands of
  seat rows in one transaction (ADR-009).
- **Production failures it prevents:**
  - children silently not saved (or saved without their parent link) because only one side was set;
  - children deleted by accident: `cascade = REMOVE` on a link that is not true ownership;
  - a show committed with half its seats because the work was split over several transactions.

## 2. Minimal How

- **Parent with owned children** (`catalog/internal/domain/Venue.java`):

  ```java
  @OneToMany(mappedBy = "venue", cascade = CascadeType.ALL, orphanRemoval = true,
             fetch = FetchType.LAZY)
  private List<VenueSection> sections = new ArrayList<>();

  public VenueSection addSection(String name, int rows, int seats, PriceTier tier, Clock clock) {
    // rules first (rows > 0, unique name), then BOTH sides of the link
    VenueSection section = new VenueSection(this, name, rows, seats, tier, Instant.now(clock));
    sections.add(section);
    return section;
  }

  public List<VenueSection> getSections() { return List.copyOf(sections); } // no .add() past the rules
  ```

- **Child = owning side** (`VenueSection.java`): `@ManyToOne(fetch = LAZY, optional = false)
  @JoinColumn(name = "venue_id")`, constructor **package-private** so only `Venue.addSection`
  can create one.
- **Value objects instead of child entities** (`Show.java`): prices have no id and no life of
  their own:

  ```java
  @ElementCollection
  @CollectionTable(name = "show_pricing", joinColumns = @JoinColumn(name = "show_id"))
  private Set<ShowPrice> prices = new HashSet<>();   // ShowPrice is an @Embeddable record
  ```

- **Other aggregates by id, not by object:** `Show` holds `UUID eventId, venueId`; `Event` holds
  `UUID organizerId`; `ShowSeat` holds `UUID showId` (other module, no FK at all).
- **Ids made in Java** (`UUID.randomUUID()` in each `create`/`schedule` factory) → the entity
  has its id before any SQL (needed for batching, see the batch-inserts card).
- **Dirty checking instead of `save`** (`EventService.update`): load → call
  `event.updateDetails(...)` → `events.flush()` → Hibernate writes
  `UPDATE … SET …, version = version + 1 WHERE id = ? AND version = ?`.
- **Settings** (`application.yml`): `spring.jpa.open-in-view: false` (no lazy loading in
  controllers), `ddl-auto: validate` (Flyway owns the schema; Hibernate only checks it).

## 3. How It Breaks

| Failure | What you see |
| --- | --- |
| Only the list side set (`venue.getSections().add(s)` with `s.venue == null`) | child row not written, or `not-null property references a null or transient value` |
| `cascade` missing on the parent | `TransientObjectException` / `TransientPropertyValueException` at flush |
| Lazy collection read after the transaction (open-in-view off) | `LazyInitializationException: could not initialize proxy - no Session` |
| Entity returned from a controller | the same exception during JSON writing, or internal fields leaking |
| `repository.save()` on an entity with an id set in Java and a primitive `@Version` | Spring Data thinks it is NOT new → `merge()` → one SELECT per entity before the INSERT |
| Using the object passed to `save()` after a merge | changes to it are not tracked: `save()` returned a different, managed copy |
| `@OneToMany` to an unbounded collection (e.g. event → all its shows) | adding one child loads them all; memory and time grow with the data |
| Two writers change the same row | lost update: the second commit silently overwrites the first |
| Child writes in their own transaction (default `REQUIRED` called without an outer transaction) | half-created data: a show without seats |

## 4. How To Handle

| Failure (section 3) | Guard | Proved by |
| --- | --- | --- |
| One side only | helper methods set both sides; children only via `addSection` (package-private constructor); `getSections()` returns a copy | `VenueTest` (9), `VenueIntegrationTest` "children saved and linked" |
| Missing cascade | `cascade = ALL` + `orphanRemoval` on true ownership only | `VenueIntegrationTest` (18) |
| Lazy after the transaction | build view records (`VenueView.from`, `ShowView.from`) **inside** `@Transactional`; fetch join for lists (`findAllWithSections`) | `VenueIntegrationTest` list test |
| Entity in controller | services return records; ArchUnit keeps `internal` private | `ModuleBoundaryTest` |
| `save()` → merge per seat | `entityManager.persist()` for bulk inserts (`JpaSeatInventory`) | `SeatBatchingDrillTest`: 10,000 seats, 1 prepared statement |
| Merged copy | `Show saved = shows.save(show);` then use `saved` | `ShowIntegrationTest` (24) |
| Unbounded `@OneToMany` | separate aggregate linked by id (`Show.eventId`) | design (notes Q22.5) |
| Lost update | `@Version` + `If-Match` → 412 (ADR-011) | `EventOptimisticLockIntegrationTest` (2), `EventIntegrationTest` 412 tests |
| Split transaction | one `@Transactional` in `ShowService`; `SeatInventory` is `MANDATORY` | `SeatInventoryIntegrationTest` (no transaction → `IllegalTransactionStateException`), `ShowCreationRollbackIntegrationTest` |

## 5. How To Check

- See the SQL Hibernate sends: `logging.level.org.hibernate.SQL=DEBUG` (and
  `org.hibernate.orm.jdbc.bind=TRACE` for the values), only locally.
- Count statements in a test: `entityManagerFactory.unwrap(SessionFactory.class).getStatistics()`
  → `getPrepareStatementCount()`, `getEntityLoadCount()` (see `SeatBatchingDrillTest`).
- Schema vs mapping: the app refuses to start on a mismatch (`ddl-auto: validate`); the Flyway
  test starts it.

### 5a. Evidence (2026-12-14 to 2026-12-26)

- Part 4a red run: 46 tests, 25 red (no venue code yet); green after the build: `VenueTest` 9/9,
  `VenueIntegrationTest` 18/18.
- Part 4b: `EventOptimisticLockIntegrationTest` 2/2: a stale write raises
  `ObjectOptimisticLockingFailureException`, and dirty checking alone raises the version to 1.
- Part 4c: `ShowCreationRollbackIntegrationTest` 1/1 (seat generation fails → no show, no
  prices); `SeatInventoryIntegrationTest` 5/5 (no transaction → `IllegalTransactionStateException`;
  caller rollback → 0 seats).
- Full `./mvnw verify` after 4c: 304 tests, 0 failures (commit 643d225).

### 5b. Break-it drills

None run yet for this card (the P1-T4 drill was about batching). Suggested, each with a
prediction first:

1. Remove `mappedBy` from `Venue.sections` → predict the extra table Hibernate expects
   (`ddl-auto: validate` fails at startup).
2. Build `VenueView` after the transaction (move `from(...)` into the controller) → predict
   `LazyInitializationException`.
3. Change `JpaSeatInventory` to call a repository `save()` and rerun the drill → predict the
   SELECT count.

## 6. Trade-offs

| Choice | Gain | Cost |
| --- | --- | --- |
| Bidirectional `@OneToMany` (venue ↔ sections) | navigate both ways; cascade + orphan removal | helper methods needed; easy to break by setting one side |
| Unidirectional by id (`Show.eventId`) | small aggregates, no accidental loading | no `show.getEvent()`; load the event explicitly |
| `@ElementCollection` for prices | no ids, no repository, saved with the show | no queries on prices alone; a collection change rewrites rows |
| Rich entity methods (`publish()`, `schedule()`) | rules in one place, unit-testable without Spring | more code than setters |
| `open-in-view: false` | no hidden queries during JSON writing | views must be built inside the transaction |
| Ids made in Java (UUID) | batching works; id known before INSERT | 16-byte keys; `save()` needs care (merge) |

## 7. Interview Line

**30 seconds:** A JPA entity is new, managed, detached or removed. Managed entities live in a
per-transaction map and Hibernate writes their changes at commit by itself, which is why my
update use cases never call `save`. For parent-child data I make the child's `@ManyToOne` the
owning side, set both sides through helper methods, and cascade only where the parent truly owns
the child, like a venue and its sections. Everything one request creates, a show with its prices
and every seat, happens in one transaction, so it all commits or none of it does.

**3 minutes:**

1. **Mechanism:** the persistence context is keyed by id; dirty checking compares each managed
   entity with its loaded snapshot at flush and sends UPDATEs; `@Version` adds
   `AND version = ?` so a lost update becomes an exception (we map it to 412).
2. **Ownership:** venue → sections is a true aggregate (cascade ALL, orphan removal, package-private
   child constructor). Show → event is not: the show stores the event's id, because an event can
   have hundreds of shows. Show prices are value objects (`@ElementCollection` of a record).
3. **A failure I saw:** with ids made in Java, Spring Data's `save()` cannot tell new from
   existing and falls back to `merge()`, a SELECT per entity. For 10,000 seats I call `persist()`.
4. **Transactions across modules:** seats belong to the booking module; catalog calls its facade,
   whose method is `Propagation.MANDATORY`, so the seats can only be written inside the show's
   transaction. Tests prove rollback from both sides.
5. **Larger scale:** for millions of rows the persistence context itself becomes the cost; I would
   use a StatelessSession, `JdbcTemplate.batchUpdate` or Postgres `COPY`, and keep JPA for the
   business writes.
