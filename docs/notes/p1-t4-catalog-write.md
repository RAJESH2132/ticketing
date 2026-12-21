# P1-T4 Catalog write side: questions and answers

Every question the learner asks or answers during P1-T4, with the answer. Plan and status: `docs/progress.md`.

## Q1. Step 1 EXPLAIN (2026-12-14)

**What:** organizers build the catalog: venue (with sections) → event → shows → prices. Creating a
show generates ALL its seat rows at once (a 5,000-seat hall = 5,000 inserts), in one transaction.

**JPA entity lifecycle:**

| State | Means |
| --- | --- |
| new (transient) | plain Java object, Hibernate does not know it |
| managed | in the persistence context; changes are saved automatically at flush/commit (dirty checking) |
| detached | the transaction/context ended; changes are no longer tracked |
| removed | delete scheduled; the DELETE runs at flush |

**Cascade** = "do the same to my children" (persist the parent → children persisted too).
**Orphan removal** = "a child taken out of the parent's collection is deleted".
**Bidirectional pitfall:** set only one side of a parent-child link and memory and database disagree.

**Batching:** by default every insert is one network round trip (5,000 seats = 5,000 trips). With
`hibernate.jdbc.batch_size=50` Hibernate sends 100 batches. It only works when the id is known
BEFORE the insert.

**Failure it prevents:** "create show" takes 40 s on a stadium and times out halfway; without one
transaction you are left with a show that has half its seats.

Check questions (2026-12-14):

1. Why does `GenerationType.IDENTITY` stop Hibernate from batching inserts, and why do our
   Java-generated UUIDs not have this problem?

   Learner: "Hibernate needs the database-generated ID immediately after each INSERT, which
   prevents insert batching. With Java-generated UUIDs, IDs are already available before
   insertion, so Hibernate can batch inserts." **Correct.**

   Add for the interview: *why* immediately? `persist()` must return a **managed** entity, and
   the persistence context is a map keyed by id. With IDENTITY the only way to get the id is to
   run the INSERT right now, inside `persist()`, so Hibernate cannot hold inserts back and send
   them together. (SEQUENCE with a pooled allocation also batches: Hibernate reserves e.g. 50 ids
   per sequence call.)

2. `Event.shows` has `cascade = ALL, orphanRemoval = true`; you call
   `event.getShows().remove(show)` and commit. What happens? Without `orphanRemoval`?

   Learner: "With orphanRemoval the Show row is deleted at commit. Without it, the row remains
   (the relationship may be updated to NULL if both sides are synchronized and the FK is
   nullable)." **Correct**, including the nullable-FK nuance.

   Add for the interview: in a bidirectional mapping the **owning side** is `Show.event`
   (the `@ManyToOne`, the side with the foreign key column). Without orphan removal, removing
   from the list alone changes **nothing** in the database: Hibernate ignores the inverse side
   (`mappedBy`) when writing. You must also call `show.setEvent(null)`, and with our
   `event_id NOT NULL` that would fail with a constraint violation. Hence helper methods
   `addShow`/`removeShow` that keep both sides in step.

## Q2. Who writes `show_seats`? (2026-12-14)

SPEC puts `show_seats` in the **booking** module, but the **catalog** module creates the show, and
a module may not touch another module's tables (SPEC 0.6). Learner: "go as per industry standards".

**Answer: option A, a facade.** Booking publishes `SeatInventory.generateSeats(showId, blocks)` in
its top-level package; catalog calls it inside its own `@Transactional` method. One transaction →
show and seats commit together or not at all.

| Need between two modules | Usual tool | Why |
| --- | --- | --- |
| Both writes must succeed or fail together (strong consistency) | synchronous facade call, same transaction | simplest way to get all-or-nothing |
| The other module may catch up later (eventual consistency) | domain event (later: outbox + Kafka, Phase 3) | loose coupling, no shared transaction |

Interview line: "In a modular monolith, I use a facade call when I need all-or-nothing, and
events when the other side can be eventually consistent. Seat generation is all-or-nothing, so
the catalog calls a booking facade inside one transaction; the facade uses `MANDATORY`
propagation so it can never run without a caller's transaction." Recorded as ADR-009.

## Q3. First red run: 3 errors, "initializationError", 0 tests ran (2026-12-14)

Root cause in `target/surefire-reports/...VenueIntegrationTest.txt`:
`IllegalStateException: Could not find a valid Docker environment` (Testcontainers).

How to read it: the containers start in the **static block** of `PostgresIntegrationTest`. A
static block that throws gives `ExceptionInInitializerError` for the first class that loads it
(VenueIntegrationTest), and the JVM marks the class as broken, so every later class gets
`NoClassDefFoundError: Could not initialize class ...`. One cause, three different-looking errors.
Fix: start Docker Desktop, wait until `docker info` answers, run again. (Same as P1-T3 3b.)

Lesson: when Maven shows `initializationError` and "Tests run: N" equals the number of CLASSES,
no test method ran: look for the first `Caused by` in the surefire report, not at the test code.

## Q4. V6 migration: blanks filled and fixed by Claude on request (2026-12-14)

Learner wrote (a), (b) correctly; asked Claude to fill the rest.

| Blank | Learner | Final | Why |
| --- | --- | --- | --- |
| (c) | `NOT NULL venues(id)` | `NOT NULL REFERENCES venues(id)` | `REFERENCES` is the keyword that makes a foreign key; without it the line is a syntax error |
| (d) | `UNIQUE (id, venue_id)` | `UNIQUE (venue_id, name)` | `id` is already unique (PK), so any pair containing it is always unique: the constraint could never fire. The rule is "a section NAME once per VENUE" |
| (e), (f) | - | `CHECK (row_count > 0)`, `CHECK (seats_per_row > 0)` | a section with 0 rows or seats makes no seats |
| (g) | - | `CHECK (price_tier IN ('STANDARD', 'PREMIUM', 'VIP'))` | same style as V5's role CHECK; the DB rejects 'GOLD' even if the app has a bug |
| (h) | - | no extra index | Postgres indexes every UNIQUE constraint; a composite index serves queries on its **leading** column, so `(venue_id, name)` already covers "WHERE venue_id = ?" |

Interview line: "Postgres does not index foreign keys automatically. I check whether an
existing composite index already starts with the FK column before adding one, because every
extra index slows inserts and updates."

Why (d) matters later: `show_seats` identifies a seat by (show, section **name**, row, number);
two "Stalls" in one venue would make two seats with the same identity.

## Q5. Should GET /venues return everything, or page by page? (2026-12-14)

**Pagination** = return a limited number of items plus a pointer to the next page (phone-book
analogy: show one page, say "the next page starts at Sharma").

| | Offset (`?page=3&size=20`) | Cursor / keyset (`?cursor=...`) |
| --- | --- | --- |
| SQL | `ORDER BY name LIMIT 20 OFFSET 40` | `WHERE (name, id) > ('Palace', 'abc') ORDER BY name, id LIMIT 20` |
| Deep pages | slow: reads and throws away all earlier rows | fast: jumps there through the index |
| Rows inserted while paging | items shift: duplicates or gaps | stable |
| Jump to page 7 | yes | no, only "next" |

SPEC 7.2: lists that can grow use cursor pagination, response `{items, nextCursor}`.

Options: A bare array; B full cursor now; C bare array with a cap (hides item 201: hidden bug);
**D envelope now, real cursor later**.

Learner: "what do you suggest, as per industry standards". **Decision D** (ADR-010):
`{"items": [...all venues...], "nextCursor": null}`.

Why: changing a list from `[...]` to `{items, nextCursor}` later is a **breaking change** for
every client. Google's API guidelines (AIP-158) require list methods to be paginated from the start
for this reason; Stripe and GitHub wrap every list. The envelope costs one small record now; the
keyset machinery (P1-T5) can be plugged in later without changing the shape. `nextCursor: null`
honestly means "no further page". Trigger to revisit: a few hundred venues or a city filter.

Interview line: "I return every list in a page envelope from day one, because adding pagination
later is a breaking change. Lists that grow without limit get keyset pagination; a small reference
list like venues returns all items with nextCursor null until it grows."

## Q6. UserIdentity uses a static method, VenueSection a constructor: why? (2026-12-14)

The point is **who may create the object**, not constructor vs method.

| Class | Created by | How | Why |
| --- | --- | --- | --- |
| `UserIdentity` | a service in another package | `public static link(...)` | stands alone; the name says why it is created |
| `Venue` | `VenueService` | `public static create(...)` | same pattern |
| `VenueSection` | only `Venue.addSection` | package-private constructor | a section never exists without its venue; outside code could skip the duplicate-name check or set only one side of the link |

Package-private = no access keyword → only classes in the same package (`catalog.internal.domain`)
can call it. A package-private static factory would work as well; visibility is what matters.
Analogy: anyone can open a shop (`Venue.create`), but you can't build a room on your own; you
ask the shop to add one (`venue.addSection`).

equals/hashCode: by id. `id.hashCode()` is safe here because our ids are set in Java at creation
and never change (same as `User`, `UserIdentity`). With DATABASE-generated ids the id is null until
the INSERT, so the hash would change after save and the entity would get lost in a HashSet; there
`getClass().hashCode()` is the safe choice.

Interview line: "Child entities of an aggregate get a package-private constructor, so the only way
to create one is through the aggregate root, which enforces the rules and sets both sides."

## Q7. Step 3 in detail: repository, command, view, service (2026-12-15)

The learner found this step confusing and asked Claude to write it, check it, and keep detailed
notes for revision. Files 1-2 typed by the learner (correct); file 3 blanks filled and file 4
written by Claude. Check: compiles, `VenueTest` 9/9, `ModuleBoundaryTest` 2/2, Checkstyle 0.

### 7.1 The big picture: who calls whom

```
HTTP POST /api/v1/venues  (JSON)
        │
        ▼
api/VenueController           (step 4)  JSON → CreateVenueRequest (validated) → CreateVenueCommand
        │ calls
        ▼
application/VenueService       @Transactional ── opens ONE transaction ───────────────┐
        │  Venue.create(...)            domain: new venue, id made in Java              │
        │  venue.addSection(...) x N    domain: rules checked, both sides linked        │
        │  venues.save(venue)           infra: Hibernate plans INSERTs                  │
        │  VenueView.from(venue)        reads the sections while the transaction is open│
        ▼                                                                               │
  commit: INSERT venues (1 row) + INSERT venue_sections (N rows), all or nothing ◄─────┘
        │ returns VenueView (plain record, no entity)
        ▼
api/VenueController  → 201 + JSON
```

Layers (SPEC 0.6): api → application → domain → infra. Arrows only go DOWN.

| Layer | Package | Our file | Its one job |
| --- | --- | --- | --- |
| api | `catalog.internal.api` | `VenueController`, `CreateVenueRequest` (step 4) | HTTP + JSON + validation; knows nothing about the database |
| application | `catalog.internal.application` | `VenueService`, `CreateVenueCommand`, `VenueView` | the use case: transaction boundary, orchestrates domain + repository |
| domain | `catalog.internal.domain` | `Venue`, `VenueSection`, `PriceTier` | the rules (no duplicate names, rows > 0, both sides linked) |
| infra | `catalog.internal.infra` | `VenueRepository` | talks to the database |

### 7.2 File by file

**`VenueRepository`** (infra)

```java
public interface VenueRepository extends JpaRepository<Venue, UUID> {
  @Query("select distinct v from Venue v left join fetch v.sections order by v.name, v.id")
  List<Venue> findAllWithSections();
}
```

- An **interface only**: Spring Data creates the class at startup. `JpaRepository<Venue, UUID>` =
  "entity Venue, id type UUID" and gives `save`, `findById`, `findAll`, `delete`, ... for free.
- The query is **JPQL**, not SQL: it names the entity `Venue` and the field `v.sections`, not the
  tables. Hibernate turns it into SQL with a JOIN on `venue_sections.venue_id`.
- **`left join fetch v.sections`**: load the venues AND their sections in ONE query and fill the
  `sections` list right away. `left` keeps a venue with no sections (an inner join would drop it).
- **`distinct`**: a venue with 2 sections comes back from the SQL join as 2 rows. `distinct`
  makes Hibernate return that venue once, not twice. (Hibernate 6+ removes these duplicates by
  itself for fetch joins, but writing `distinct` states the intent and is what interviewers expect.)
- **`order by v.name, v.id`**: a stable order. `id` breaks ties when two venues share a name;
  the same pair is the future keyset cursor (ADR-010).

**Why not just `findAll()`?** The **N+1 problem**: `findAll()` = 1 query for venues; then
touching each venue's lazy `sections` = 1 more query PER venue. 50 venues = 51 queries. The fetch
join does it in 1. Main topic of P1-T5 (with query-count assertions).

**`CreateVenueCommand`** (application)

```java
public record CreateVenueCommand(String name, String city, String address, ZoneId timezone,
                                 List<Section> sections) {
  public record Section(String name, int rowCount, int seatsPerRow, PriceTier priceTier) {}
}
```

- The service's **input**: "what do you want me to do", in plain Java types (`ZoneId`, enum).
- Why not take the web request object (`CreateVenueRequest`) directly? The application layer must
  not depend on the api layer (arrows go down). The same use case could later be called from a
  CSV import or a Kafka message; none of them has an HTTP request.
- A **record** = an immutable data carrier; Java writes the constructor, getters (`name()`),
  equals, hashCode, toString.

**`VenueView`** (application)

```java
public record VenueView(UUID id, String name, String city, String address, String timezone,
                        int capacity, List<SectionView> sections) {
  public record SectionView(UUID id, String name, int rowCount, int seatsPerRow, PriceTier priceTier) {}
  static VenueView from(Venue venue) { ...copy every value out of the entity... }
}
```

- The service's **output**: a plain copy of the data, no Hibernate inside.
- Why not return the `Venue` entity? (1) SPEC 0.6: entities never leave the module and are never
  returned from controllers. (2) **`LazyInitializationException`**: `sections` is lazy; we set
  `spring.jpa.open-in-view: false`, so the transaction (and the Hibernate session) closes when the
  service method returns. If the controller then touched `venue.getSections()`, Hibernate could
  no longer load them → exception. `from(...)` runs INSIDE the service method, so everything is
  read while the session is open.
- (3) Security: the JSON shape is chosen on purpose; a new entity field never leaks out by accident.
- `timezone` becomes a String (`getTimezone().getId()` → `"Asia/Kolkata"`) for the JSON.

**`VenueService`** (application)

```java
@Service
public class VenueService {
  private final VenueRepository venues;
  private final Clock clock;

  VenueService(VenueRepository venues, Clock clock) { ... }   // constructor injection

  @Transactional
  public VenueView create(CreateVenueCommand command) {
    Venue venue = Venue.create(command.name(), command.city(), command.address(),
                               command.timezone(), clock);
    for (CreateVenueCommand.Section s : command.sections()) {
      venue.addSection(s.name(), s.rowCount(), s.seatsPerRow(), s.priceTier(), clock);
    }
    venues.save(venue);
    return VenueView.from(venue);
  }

  @Transactional(readOnly = true)
  public List<VenueView> list() {
    return venues.findAllWithSections().stream().map(VenueView::from).toList();
  }
}
```

- **Constructor injection**: Spring sees one constructor and passes the beans in. Fields are
  `final` (cannot be swapped later) and a unit test can call `new VenueService(fakeRepo, clock)`.
  No `@Autowired` on fields (SPEC 7.9 ArchUnit rule: no field injection).
- **`Clock`**: SPEC 7.7, never `Instant.now()` without a clock; tests use a fixed clock.
- **`@Transactional` on `create`**: Spring wraps the method in a proxy: begin transaction → run
  method → commit (or rollback on a RuntimeException). Everything inside is all-or-nothing.
- **One `save` saves N+1 rows**: `save(venue)` makes the venue **managed** (entity lifecycle:
  new → managed). `cascade = ALL` passes `persist` on to every section. At commit Hibernate
  **flushes**: INSERT venue, then INSERT each section (parent first, because of the FK).
- **What if a rule fails?** `addSection` throws `IllegalArgumentException` (a RuntimeException)
  before `save` → the transaction rolls back → nothing written. (The DTO validation in step 4
  catches bad input even earlier, with a 400.)
- **`readOnly = true` on `list`**: Hibernate does not keep "before" snapshots of the loaded
  objects to compare at commit (no dirty checking) → less memory and CPU; it also documents
  "this method never writes". Some drivers/databases can route read-only transactions to a replica.

### 7.3 Entity lifecycle during `create` (links to card jpa-entity-lifecycle)

| Moment | Venue state | Sections state | SQL sent |
| --- | --- | --- | --- |
| `Venue.create(...)` | new (transient) | - | none |
| `addSection(...)` x2 | new | new | none |
| `venues.save(venue)` | **managed** | **managed** (cascade) | none yet (inserts are queued) |
| commit → flush | managed | managed | INSERT venues; INSERT venue_sections x2 |
| method returned | detached | detached | none |

Because our ids are made in Java, `save` does not need to run the INSERT early to learn the id
(IDENTITY would). The inserts wait for the flush, which is what makes batching possible (4c/4d).

### 7.4 Check questions for revision (answer later)

1. Why does the service return `VenueView` and not `Venue`? Give two reasons.
2. What happens in the database if the 2nd `addSection` throws? Why?
3. `findAll()` vs `findAllWithSections()` for 50 venues: how many queries each?
4. Why `left` join and not a plain `join`?

### 7.5 Interview lines

- "The service owns the transaction. It builds the aggregate through the root (`Venue.create`,
  `addSection`), saves once, and cascade persists the children: all or nothing."
- "I never return entities from a service: I map to a view inside the transaction. That avoids
  `LazyInitializationException` with open-in-view off and keeps the API shape deliberate."
- "Lists that need children use a fetch join, so one query loads everything and there is no N+1."

## Q8. How much is left in P1-T4? (2026-12-15)

| Part | What | Status | Rough size |
| --- | --- | --- | --- |
| 4a Venues | step 4 controller + request DTOs + validation + security rule; full run; commit | steps 1-3 done (about 75%) | 1 session |
| 4b Events | V7 `events`; create/update (owner or ADMIN, If-Match version); state machine DRAFT → PUBLISHED → CANCELLED; matrix rows + IDOR test (ADR-008) | not started | 2 sessions (biggest part) |
| 4c Shows + seats | V8 `shows`, `show_pricing`, `show_seats`; booking facade `SeatInventory` (ADR-009); all seats in one transaction; seat count test; 5,000 seats < 1 s | not started | 1-2 sessions |
| 4d Finish | break-it 10,000 seats with and without batching (record both times); cards sections 2-7; quiz; README; verify; PR | not started | 1 session |

About 5-6 sessions in total. 4b reuses what 4a taught (entity, service, controller, validation),
so it goes faster; the new ideas there are the state machine, optimistic locking with `If-Match`,
and ownership.

## Q9. Step 4, pieces 1-3 in detail: request DTO and custom validators (2026-12-17)

Learner typed `ValidTimezone` (blanks a, b correct; one typo fixed: `groups default` →
`groups() default`, an annotation element is declared like a method, with `()`), then asked
Claude to create and fill the rest: `UniqueSectionNames`, `CreateVenueRequest`.
Check: compiles, `VenueTest` 9/9, 0 Checkstyle violations.

### 9.1 Where validation sits in the request

```
JSON body ──► Jackson: JSON → CreateVenueRequest       unknown enum "GOLD" fails HERE
                │                                        → HttpMessageNotReadableException → 400
                ▼
            @Valid on the controller parameter (piece 4)
                │  Hibernate Validator runs every annotation on every field,
                │  and (because of List<@Valid ...>) on every field of every section
                │  any failure → MethodArgumentNotValidException
                │              → GlobalExceptionHandler → 400 VALIDATION_FAILED + errors[]
                ▼
            request.toCommand()  → VenueService.create(...)   (only valid data gets here)
```

### 9.2 Three layers of defence (each with its own job)

| Layer | Where | Job | Caller sees |
| --- | --- | --- | --- |
| DTO validation | `CreateVenueRequest` annotations | tell the CALLER exactly which field is wrong | 400 + `{"field": "sections[0].rowCount", ...}` |
| Domain rules | `Venue.addSection` | protect the rules even if a future caller (import job, test) skips the DTO | 500 (a bug, not bad input) |
| Database | V6 CHECK / UNIQUE / FK | last line, protects data from ANY writer (even raw SQL) | 500 |

### 9.3 The standard annotations used

| Annotation | Meaning | Why here |
| --- | --- | --- |
| `@NotBlank` | not null, not "", not "   " | names, city, address, timezone |
| `@Size(max = 200)` | at most 200 characters | matches `varchar(200)`; without it a long name reaches Postgres and fails with a 500 |
| `@NotEmpty` | list has at least 1 item | a venue without sections makes no seats |
| `@Positive` | > 0 | rows and seats per row |
| `@NotNull` | must be present | `priceTier` (an enum can be null if the JSON leaves it out) |
| `List<@Valid SectionRequest>` | also validate INSIDE every list item | gives error paths like `sections[0].rowCount` |

Note on `int` vs `Integer`: `int rowCount` missing from JSON becomes `0`, which `@Positive`
rejects, so "missing" and "zero" both give a 400. With `Integer` it would be `null`, and you
would need `@NotNull` too.

### 9.4 A custom constraint: the two parts

```java
@Constraint(validatedBy = ValidTimezone.Validator.class)   // links label → checker
@Target(ElementType.FIELD)                                  // may be put on fields
@Retention(RetentionPolicy.RUNTIME)                         // still visible when the app runs
public @interface ValidTimezone {                           // PART 1: the label
  String message() default "must be an IANA time zone, e.g. Asia/Kolkata";
  Class<?>[] groups() default {};                           // required by the spec (rarely used)
  Class<? extends Payload>[] payload() default {};          // required by the spec (rarely used)

  class Validator implements ConstraintValidator<ValidTimezone, String> {  // PART 2: the checker
    public boolean isValid(String value, ConstraintValidatorContext context) {
      if (value == null) return true;                       // "missing" is @NotBlank's job
      return ZoneId.getAvailableZoneIds().contains(value);  // the real check
    }
  }
}
```

- `ConstraintValidator<A, T>`: A = which annotation, T = the type of the field it checks
  (`String` for timezone, `List<SectionRequest>` for sections).
- `message`, `groups`, `payload`: the Bean Validation spec requires all three on every
  constraint annotation; forgetting one gives an error at startup.
- `@Retention(RUNTIME)`: without it the annotation is thrown away at compile time and the
  validator silently never runs.
- **null → true** is the convention: each constraint checks one thing, so they combine cleanly
  (`@NotBlank @ValidTimezone` = "present AND real").
- Why `getAvailableZoneIds()` and not `ZoneId.of(value)` in a try/catch? `ZoneId.of("+05:30")`
  succeeds (a fixed offset), but SPEC 5.1 wants an IANA region name, which knows about daylight
  saving changes; offsets are not in the available-ids set. Also: no exceptions for control flow.

### 9.5 Why a custom annotation and not `@AssertTrue`

| Way | Error field | Verdict |
| --- | --- | --- |
| `@AssertTrue boolean isSectionNamesUnique()` on the record | `sectionNamesUnique` (from the method name) → the test wants `sections` | simpler, wrong field name, not reusable |
| `@UniqueSectionNames` on the `sections` field | `sections` | standard, reusable, named after the field the client must fix |

`UniqueSectionNames` counts distinct names and compares with the list size:
`["Stalls", "Stalls"]` → 1 distinct vs 2 items → invalid. The comparison is exact (case
matters), the same as the domain rule and the database UNIQUE.

### 9.6 `toCommand()` and mass assignment

- The request has NO `id` field. Jackson ignores unknown JSON fields (Spring Boot default), so a
  client's `"id": "..."` never reaches our code; the server makes the id. That is the
  mass-assignment defence (SPEC 7.4), proven by `should_ignoreIdFromBody_when_clientSendsItsOwnId`.
- `toCommand()` converts web types to use-case types (`String` timezone → `ZoneId`). It runs only
  after validation, so `ZoneId.of(timezone)` cannot fail.
- `toCommand()` is package-private: only the controller (same package) calls it.

### 9.7 Check questions for revision

1. Which exception and which status does a JSON `"priceTier": "GOLD"` produce, and why is it a
   different exception from `"rowCount": 0`?
2. Why does `ValidTimezone.Validator` return `true` for null?
3. What would the error `field` be with `@AssertTrue isSectionNamesUnique()`, and why is that worse?
4. Name the three layers that reject a section with 0 rows, and what the caller sees from each.

### 9.8 Interview lines

- "I validate at the edge with Bean Validation for clear 400s naming the field, keep the same rules
  in the domain as invariants, and back them with database constraints."
- "A custom constraint is an annotation plus a ConstraintValidator; it returns true for null so it
  composes with @NotNull/@NotBlank, and @Valid on the list's type argument cascades into each item."

## Q10. Step 4, pieces 4-6 in detail: controller, @PreAuthorize, SecurityConfig (2026-12-20)

Learner typed `VenuePageResponse` (correct), `VenueController` and the `SecurityConfig` change,
and asked Claude to check and fix mistakes and blanks. Check (Docker was off, so no integration
tests): compiles, `VenueTest` 9/9, `ModuleBoundaryTest` 2/2, `ModuleRulesTest` 4/4, Checkstyle 0.

### 10.1 Mistakes found and fixed

| # | Learner wrote | Fixed to | Why |
| --- | --- | --- | --- |
| 1 | `@PreAuthorize("hasRole('ADMIN')")` | `hasAnyRole('ORGANIZER', 'ADMIN')` | SPEC 6: venues are created by ADMIN **or** ORGANIZER; with ADMIN only, the organizer tests and the matrix row ORGANIZER → 201 fail with 403 |
| 2 | `@Validated` | `@Valid` (`jakarta.validation.Valid`) | Both trigger validation of a `@RequestBody` in Spring MVC, but `@Valid` is the standard Jakarta annotation and the one that cascades (we use it in `List<@Valid ...>` too). `@Validated` is Spring's own; its extra feature is validation **groups**, which we do not use |
| 3 | `createVenueRequest` | `CreateVenueRequest` | Java class names are case-sensitive: compile error |
| 4 | `request.)` | `request.toCommand());` | blank + missing `;` |
| 5 | `venueService.list , )` | `venueService.list(), null);` | a method call needs `()`; `nextCursor` is `null` (ADR-010: "no further page") |
| 6 | SecurityConfig: GET matcher put **between** the auth POST matchers and their `.permitAll()` | `.permitAll()` after the auth matchers, then `.requestMatchers(HttpMethod.GET, "/api/v1/venues").permitAll()` | each `requestMatchers(...)` must be followed by its rule (`permitAll`, `authenticated`, ...). `requestMatchers(...).requestMatchers(...)` does not compile, and the meaning "these URLs → this rule" is lost |

### 10.2 The final controller, line by line

```java
@RestController                         // every method returns JSON (not an HTML view)
@RequestMapping("/api/v1/venues")       // base path for all methods in this class
class VenueController {                 // package-private: only Spring needs to see it
  private final VenueService venueService;

  VenueController(VenueService venueService) { this.venueService = venueService; }  // constructor injection

  @PostMapping                          // POST /api/v1/venues
  @ResponseStatus(HttpStatus.CREATED)   // 201 instead of the default 200
  @PreAuthorize("hasAnyRole('ORGANIZER', 'ADMIN')")   // role check ON the method → 403 for USER
  VenueView create(@Valid @RequestBody CreateVenueRequest request) {
    //            │      └ JSON body → record (Jackson)
    //            └ run Bean Validation → 400 VALIDATION_FAILED if anything is wrong
    return venueService.create(request.toCommand());   // web shape → use-case shape
  }

  @GetMapping                           // GET /api/v1/venues
  VenuePageResponse list() {
    return new VenuePageResponse(venueService.list(), null);   // {items, nextCursor: null}
  }
}
```

The controller is thin on purpose: no business rules, no repository, no transaction. Its only
jobs: HTTP in, validation, call the use case, HTTP out (SPEC 7.9 ArchUnit: controllers do not use
repositories).

### 10.3 Two security checks, two places, in this order

```
request ──► SecurityFilterChain (SecurityConfig)    "do we know you?"
               │ GET /api/v1/venues → permitAll → continue, even with no token
               │ anything else with no/bad token → 401 UNAUTHENTICATED (stops here)
               ▼
            DispatcherServlet → finds VenueController.create
               ▼
            @PreAuthorize (method security proxy)  "may your ROLE do this?"
               │ USER → AccessDeniedException → GlobalExceptionHandler → 403 FORBIDDEN
               ▼
            @Valid → 400 if the body is wrong
               ▼
            VenueService.create (transaction) → 201
```

| Caller | GET /venues | POST /venues (valid body) | Decided by |
| --- | --- | --- | --- |
| anonymous | 200 | 401 | SecurityConfig (filter, before the controller) |
| USER | 200 | 403 | @PreAuthorize (method) |
| ORGANIZER | 200 | 201 | both pass |
| ADMIN | 200 | 201 | both pass |

Why `HttpMethod.GET` in the matcher: without it, `requestMatchers("/api/v1/venues").permitAll()`
would open POST too. An anonymous POST would then pass the filter and be stopped only by
`@PreAuthorize` with **403** instead of **401**: wrong meaning ("we know you" vs "we don't"), and
one missing annotation would leave creation fully open. The matrix row CREATE_VENUE / ANONYMOUS
→ 401 guards this.

Note on order: rules are checked top to bottom, first match wins; `.anyRequest().authenticated()`
must stay LAST.

### 10.4 Check questions for revision

1. An anonymous POST gets 401 but a USER POST gets 403. Which component produces each?
2. What would change if the matcher were `requestMatchers("/api/v1/venues").permitAll()` (no method)?
3. `@Valid` vs `@Validated`: when would you need `@Validated`?
4. Why is the controller not `@Transactional`?

### 10.5 Interview lines

- "Authentication is decided in the security filter chain, before routing; authorization by role is
  decided on the method with @PreAuthorize. Public reads are opened per HTTP method, never per path
  only."
- "Controllers stay thin: validate, map to a command, call the use case, map the result. The
  transaction lives in the application service."

## Q11. What is this phase about, and where does P1-T4 fit? (2026-12-21)

**The product:** an event ticket booking platform (pick a concert, choose seats, pay, get a
ticket). Goal (SPEC 0.1): working code AND a learner who can explain it in an interview.

**Phases:** 0 Foundation (done) → **1 Monolith Core (now)** → 2 Hardening → 3 Asynchronous flows
(Kafka, outbox, sagas) → 4 Distribution (services, Kubernetes) → 5 Proof and polish.
Phase 1 in one line: correctness first, speed later; never sell the same seat twice.

**Phase 1 follows the user's journey:**

```
ORGANIZER side                                     BUYER side
T1-T3  login, roles, who may do what   (done)
T4     CATALOG WRITE: venue → event → show → seats   ← now
                                                   T5 browse/search events
                                                   T6 seat map of a show
                                                   T7 book seats (concurrency ladder)
                                                   T8 pay, confirm, cancel
                                                   T9 safe retries (idempotency)
T10 error format · T11 small React UI · T12 operations basics
```

Analogy: T1-T3 = doors and keys; T4 = the shop shelves (what exists to be sold); T5-T8 = the
customers shopping. Nothing can be booked until T4 has created the seats.

**P1-T4 parts:**

| Part | Builds | Real-world meaning |
| --- | --- | --- |
| 4a (done, 52c1050) | venues + sections | "City Hall: Stalls 10x20, Balcony 5x12" |
| 4b (next) | events + state machine | "Coldplay Live" by organizer A: DRAFT → PUBLISHED → CANCELLED |
| 4c | shows + pricing + seats | "Coldplay at City Hall, 20 Jan 8 pm" → all 260 `show_seats` rows in one transaction |
| 4d | batching drill + finish | 10,000 seats with and without JDBC batching; cards, quiz, PR |

```
Venue (4a) ──┐
             ├──► Show (4c) ──► show_seats (one row per real seat, AVAILABLE)
Event (4b) ──┘       └── show_pricing per tier                │
                                                              └──► booked in T7 (HELD → BOOKED)
```

Event = WHAT, venue = WHERE, show = WHEN (one event, one venue, one time; an event can have many
shows).

**What T4 teaches:** entity lifecycle, cascade/orphan removal/owning side (4a); state machine,
optimistic locking with `@Version` + `If-Match`, ownership/IDOR on real data (4b); batch inserts
and why database-generated ids break them (4c, 4d).
