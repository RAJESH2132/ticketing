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

## Q12. Part 4b EXPLAIN: check questions on optimistic locking and the state machine (2026-12-21)

**1. Alice and Bob both open event version 3. Alice saves → version 4. Bob saves with
`If-Match: 3`. What should Bob get, and why is that better than saving?**

Learner: "Saving an old version gets 409, so that no one overrides other changes."
**Partially correct**: the idea is right; three things to add.

- **The name of the problem: a lost update.** Without a check, Bob's save silently replaces
  Alice's: both got "success", but Alice's change is gone and nobody knows.
- **What Bob does next:** reload (now version 4, with Alice's change), re-apply his edit, save with
  `If-Match: 4`. Nothing is lost; the conflict is visible.
- **Which status:** the HTTP standard (RFC 9110) says a failed `If-Match` precondition is
  **412 Precondition Failed**, and a missing required `If-Match` is **428 Precondition Required**
  (RFC 6585). 409 Conflict is what many APIs use instead. The code in the body is
  `CONFLICT_VERSION` (SPEC 7.1) either way. Decision pending (see below).

How it works, two layers:

| Layer | Check | When it catches Bob |
| --- | --- | --- |
| HTTP: `If-Match` vs current version | service compares `If-Match` with the loaded `event.version` | Bob is slow (the common case) |
| JPA `@Version` | `UPDATE events SET ..., version = 5 WHERE id = ? AND version = 4`; 0 rows → `OptimisticLockException` | Alice and Bob arrive in the same millisecond, both pass the first check |

Optimistic = "assume no conflict, detect it at write time" (no lock held while the user edits).
Pessimistic = lock the row while working (`SELECT ... FOR UPDATE`, P1-T7). For a form a human
edits for minutes, only optimistic makes sense: you cannot hold a database lock for minutes.

**2. Why `publish()` and `cancel()` instead of `setStatus(newStatus)`?**

Learner: "Based on the present status we can decide whether to change to the next state."
**Correct.** Words to add for the interview:

- **The entity guards its own rules (encapsulation, "rich domain model").** With a public
  `setStatus`, any code (a new service, a script, a bug) could jump CANCELLED → PUBLISHED; the
  rule would have to be repeated, and forgotten, in every caller. With `publish()` the rule lives
  in ONE place and cannot be bypassed. An entity with only getters and setters and the rules in
  services is called an **anemic domain model**.
- **An illegal move throws a domain exception**, unit-tested (SPEC 5.3), e.g. `publish()` on a
  CANCELLED event.
- **A transition can do more than set a field**: later `cancel()` can also record when, and (with
  shows in 4c) cancel the event's shows.
- **The method names say the business action** ("publish the event"), which reads like the
  requirements.

Event state machine (P1-T4 4b):

```
         publish()
DRAFT ─────────────► PUBLISHED
  │                      │
  │ cancel()             │ cancel()
  ▼                      ▼
CANCELLED ◄──────────────┘          CANCELLED is terminal: no way out
```

Interview line: "State changes are methods on the entity, not setters, so the allowed transitions
live in one place, illegal ones throw a domain exception, and every transition is unit-tested.
Concurrent edits are protected with optimistic locking: an ETag/If-Match on the API backed by
@Version in JPA, so a stale write is rejected instead of silently losing someone's update."

## Q13. Part 4b decisions and failing tests in detail (2026-12-21)

Learner: "go with the industry standard recommendation" → ADR-011.

### 13.1 Status codes for events (ADR-011)

| Situation | Status | Code | Why this one |
| --- | --- | --- | --- |
| `If-Match` does not match | 412 Precondition Failed | `CONFLICT_VERSION` | RFC 9110: a failed precondition is 412 |
| `PUT` with no `If-Match` | 428 Precondition Required | `PRECONDITION_REQUIRED` | RFC 6585: the server insists on a precondition (stops lost updates from careless clients) |
| two writers in the same millisecond, `@Version` rejects one | 412 | `CONFLICT_VERSION` | same meaning for the client: reload and retry |
| illegal state change, or editing a CANCELLED event | 409 Conflict | `EVENT_STATE_INVALID` | the request is fine; it conflicts with the resource's current STATE |
| organizer B touches A's event | 404 | `NOT_FOUND` | ADR-008: no enumeration |

**412 vs 409 for the client:** 412 = "your copy is old: reload, re-apply, retry". 409 = "not
allowed in this state: retrying will not help". Different codes → different client behaviour.

**Order of checks** on `PUT /events/{id}`:
`@PreAuthorize` (403) → load by id + owner (404) → If-Match present (428) → matches (412) →
state allows editing (409) → save (200, new ETag). Ownership comes before the precondition, so a
stranger always gets the same 404, whatever header they send.

**ETag / If-Match** = the HTTP way to carry a version. Response `ETag: "3"` (quotes are part of the
value: a strong ETag); the client sends `If-Match: "3"` with its next write.

### 13.2 The tests (written by Claude, tests first)

Nothing compiles until the learner creates `Event`, `EventStatus`, `EventCategory`,
`IllegalEventStateException` and `EventRepository`: the compile error is the first red.

**`catalog/internal/domain/EventTest`** (12 unit tests, no Spring): create → DRAFT, owner,
timestamps; `isOwnedBy`; allowed moves DRAFT→PUBLISHED, DRAFT→CANCELLED, PUBLISHED→CANCELLED
(updatedAt moves on); illegal moves PUBLISHED→publish, CANCELLED→publish, CANCELLED→cancel throw
`IllegalEventStateException` and leave the status unchanged; edit details in DRAFT and PUBLISHED
(status kept), edit in CANCELLED throws and changes nothing; equals by id.

**`catalog/EventIntegrationTest`** (26 HTTP tests):

| Group | Tests |
| --- | --- |
| create | organizer → 201 DRAFT, organizerId = token's sub, `ETag: "0"`; ADMIN → 201; body `id`/`organizerId`/`status` ignored (mass assignment); blank title, missing category → 400 with field; unknown category → 400; USER → 403 |
| update + If-Match | owner with "0" → 200, `ETag: "1"`; **Alice/colleague lost-update story** → first 200, second 412, Alice's title kept; no If-Match → 428; invalid body → 400, nothing changed; ADMIN edits anyone's → 200; cancelled event → 409 |
| IDOR (ADR-008) | Bob updates / publishes / cancels Alice's event → 404 and nothing changed; Bob's 404 for a real id == his 404 for a random id |
| state machine | publish → 200 PUBLISHED and `ETag: "1"` (a state change raises the version); old "0" after publish → 412; publish twice → 409; cancel PUBLISHED / DRAFT → 200; publish CANCELLED → 409; ADMIN publishes anyone's → 200; non-UUID id → 400 |
| database | status 'ARCHIVED', category 'FOOD' rejected by V7 CHECKs |

**`catalog/internal/infra/EventOptimisticLockIntegrationTest`** (2 tests, no HTTP): proves the
SECOND guard on its own.
1. Load the event (version 0) in transaction A; another writer commits a change in its OWN
   transaction (`REQUIRES_NEW`); A changes the title and commits → Hibernate sends
   `UPDATE ... WHERE id = ? AND version = 0` → 0 rows → `ObjectOptimisticLockingFailureException`;
   the other writer's title survives.
2. Load, change, commit with NO `save()` call → title and `version = 1` are in the database:
   **dirty checking** (a managed entity's changes are written at flush) plus the `@Version` bump.

**Role matrix** (+16 rows): CREATE_EVENT 401/403/201/201; UPDATE, PUBLISH, CANCEL on a random id
401/403/404/404 (the role check runs before the lookup, so USER gets 403 even for a missing id).
**Flyway** now expects 1-7.

### 13.3 Names the tests expect (the build skeleton will match)

| Class | Package | Shape |
| --- | --- | --- |
| `EventStatus` | domain | enum DRAFT, PUBLISHED, CANCELLED |
| `EventCategory` | domain | enum MUSIC, COMEDY, THEATRE, SPORTS, CONFERENCE, OTHER |
| `IllegalEventStateException` | domain | RuntimeException; message names the current status |
| `Event` | domain | `create(organizerId, title, description, category, clock)$`, `publish(clock)`, `cancel(clock)`, `updateDetails(title, description, category, clock)`, `isOwnedBy(userId)`, getters, `@Version long version` |
| `EventRepository` | infra | `JpaRepository<Event, UUID>` |

### 13.4 Check questions for revision

1. Why 412 for a stale `If-Match` but 409 for publishing a cancelled event? What does the client do
   differently?
2. Why does ownership (404) come before the `If-Match` check (428/412)?
3. If the HTTP `If-Match` check already exists, why do we still need `@Version`?
4. In the dirty-checking test there is no `save()`. How does the change reach the database?

## Q14. Build step 1 of 4b in detail: V7 and the Event domain (2026-12-21)

Learner asked for the full code in chat ("give the full versions"); learner types it.
Files: `V7__events.sql`, `EventStatus`, `EventCategory`, `IllegalEventStateException`, `Event`,
`EventRepository`.

### 14.1 V7: three choices worth explaining

| Choice | Why |
| --- | --- |
| `organizer_id uuid NOT NULL` with **no** `REFERENCES users(id)` | users belong to the identity module, events to catalog. Modules link by id only (SPEC 0.6), so they could later live in separate databases (Phase 4) without breaking a foreign key. Cost: the database no longer guarantees the user exists; the app sets the id from the signed token, so it is always a real user. |
| `version bigint NOT NULL` | the optimistic-lock counter Hibernate maintains; also the ETag value |
| CHECK on status and category | last line of defence: even raw SQL cannot write 'ARCHIVED' or 'FOOD' |
| no index on `organizer_id` yet | 4b looks events up only by primary key. "My events" lists and their indexes come with the read side (P1-T5); every index slows writes, so add it when a query needs it |

### 14.2 `@Version` step by step

```
load event        → SELECT ... → version = 3 (kept in memory)
change the title  → nothing sent yet (managed entity, dirty checking)
commit → flush    → UPDATE events SET title = ?, updated_at = ?, version = 4
                    WHERE id = ? AND version = 3
                    1 row  → fine, in-memory version becomes 4
                    0 rows → someone changed it after we loaded
                           → OptimisticLockException → Spring: ObjectOptimisticLockingFailureException
                           → (build step 2) 412 CONFLICT_VERSION
```

You never set `version` yourself; Hibernate owns it. New entity → inserted with 0.

### 14.3 The state machine lives in the entity

- No `setStatus(...)`: the only ways to change status are `publish()` and `cancel()`, each with
  a guard. Rule in ONE place, cannot be bypassed (rich domain model, notes Q12).
- "Check first, change second": the guard throws BEFORE any field changes, so a rejected call
  leaves the object exactly as it was (the unit tests assert this).
- `IllegalEventStateException` is a plain `RuntimeException` in the domain: the domain knows
  nothing about HTTP. The service (build step 2) catches it and throws the API error (409
  `EVENT_STATE_INVALID`). Why not let the global handler catch it directly? `GlobalExceptionHandler`
  lives in `com.ticketing.web`; importing `catalog.internal.*` from there would break the module
  rule (ArchUnit: internals are module-private).
- Each transition sets `updatedAt` from the injected `Clock` (SPEC 7.7, testable time).

### 14.4 `isOwnedBy(userId)`

`organizerId.equals(userId)`, never `==`: `==` compares whether two variables point to the SAME
object; two `UUID` objects with the same value are different objects, so `==` would be false and
every owner would get 404.

### 14.5 Check questions for revision

1. Why does `events.organizer_id` have no foreign key while `venue_sections.venue_id` has one?
2. Walk through what SQL Hibernate sends when you change a title and commit, and when it fails.
3. Why does the domain throw its own exception instead of an `ApiException`?
4. What would `isOwnedBy` return with `==` for a real owner, and what would the user see?

## Q15. What is the organizer_id relation, in detail? (2026-12-21)

**Question:** "I still did not get the organizer id relation, can you explain it in detail?"

### 15.1 What it is

`events.organizer_id` holds the `users.id` of the person who created the event.
Logically it points at a user. But it has **no foreign key** in the database, and
`Event` holds a plain `UUID organizerId` field, **not** `@ManyToOne User organizer`.

```
identity module (owns)            catalog module (owns)
┌──────────────────────┐          ┌──────────────────────────────┐
│ users                │          │ events                       │
│  id  uuid PK  ◄ ─ ─ ─│─ ─ ─ ─ ─ │  organizer_id uuid NOT NULL  │
│  email ...           │  by id   │  (no REFERENCES, no FK)      │
└──────────────────────┘  only    └──────────────────────────────┘

catalog module, same module → real FK is fine
venues.id ◄──────── venue_sections.venue_id  REFERENCES venues(id)
```

Dashed line = "we store the id, but the database does not enforce it".
Solid line = real foreign key.

### 15.2 Where the value comes from

1. The user logs in. `TokenService` signs a JWT with `sub = user.getId()`.
2. The user calls `POST /api/v1/events` with `Authorization: Bearer <jwt>`.
3. Spring Security checks the signature, then gives the controller a `Jwt`.
4. Controller: `UUID organizerId = UUID.fromString(jwt.getSubject());`
5. `Event.create(organizerId, ...)` stores it. The client **never** sends organizerId
   in the JSON body; if it could, anyone could create events in someone else's name.

### 15.3 Where it is used

| Use | Code | Result |
|---|---|---|
| Who owns the event | `event.isOwnedBy(callerId)` | owner or ADMIN may edit |
| Someone else's event | service throws `EventNotFound` | **404**, not 403 (ADR-008: don't reveal it exists) |
| Response | `"organizerId": "..."` | client can show "your events" |

### 15.4 Why no foreign key (the core idea)

SPEC 0.6: "No module touches another module's repositories or entities; cross-module
calls go through a facade interface or a domain event." Each module owns its tables.

| If we used FK / `@ManyToOne User` | Problem |
|---|---|
| `catalog` imports `identity.internal.domain.User` | breaks the module rule; ArchUnit test fails |
| `events` FK → `users` | the two tables can never live in different databases; Phase 3+ splits modules into services (database per service) |
| Loading an Event can load a User | catalog now depends on identity's schema changes |

So modules **link by id only** (like two services storing each other's ids).

### 15.5 What we give up, and why it's OK

| Lost guarantee | Why acceptable here |
|---|---|
| DB won't stop an organizer_id that matches no user | the id comes from a **signed** JWT, so the user existed when the event was created |
| User deleted → orphan events | users are not hard-deleted; if needed later, identity publishes a `UserDeleted` event and catalog reacts |
| No join to show the organizer's name | if needed, call an identity facade (`UserDirectory.displayName(id)`), never its repository |

### 15.6 Analogy

A theatre (catalog) keeps a list "show X was booked by customer #4711". It does not
keep a copy of the city's ID-card office (identity) inside its building. It trusts the
number because the customer showed a stamped ID card (signed JWT) at the door.

### 15.7 Interview line

"Events store `organizer_id` as a plain UUID taken from the JWT `sub`, with no foreign key,
because users belong to the identity module and modules link by id only. That keeps the
modules separable into services later. The trade-off is no referential integrity in the
database; we compensate by taking the id only from a verified token and by handling
user deletion with domain events."

### 15.8 Check questions
1. Why is `organizer_id` read from the JWT and never from the request body?
2. Why does `venue_sections.venue_id` have an FK but `events.organizer_id` does not?
3. A user tries to edit someone else's event. What status do they get, and why not 403?

## Q16. How are venue, venue section and event related? (2026-12-21)

**Question:** "How are venue, venue section and events related?"

**Short answer:** venue → sections is a real parent/child link (4a). Event and venue are
**not linked directly**. The **show** (built in 4c) is the bridge: a show = one event at one
venue at one time.

```
           (4a, built)                         (4b, built)
 venues 1 ───────< venue_sections             events
   ▲  FK venue_id, cascade, orphanRemoval        ▲
   │                                             │
   │ venue_id                       event_id     │
   └──────────────< shows >──────────────────────┘     (4c, next)
                     │ 1
          ┌──────────┴──────────┐
          ▼ N                   ▼ N
    show_pricing            show_seats   (copied from the venue's sections
   (tier → price)            when the show is created; owned by booking, ADR-009)
```

| Table | Means | Example |
|---|---|---|
| venues | a building, reusable | "Phoenix Arena, Asia/Kolkata" |
| venue_sections | the seating plan of that building | "Gold, 10 rows × 20 seats, tier PREMIUM" |
| events | what is performed, no place or time | "Coldplay Live", MUSIC, DRAFT |
| shows (4c) | event + venue + start time | "Coldplay Live @ Phoenix Arena, 20 Jan 19:00" |
| show_pricing (4c) | price per tier for that show | PREMIUM = 500000 paise |
| show_seats (4c) | one row per real seat for that show | Gold / A / 7 / AVAILABLE |

**Why the event does not hold a venue_id:** one event can run many times in many places
(a tour). Putting `venue_id` on the event allows only one place. The show carries both ids.

**Why seats are copied per show:** the venue says "Gold has 200 seats"; each show needs its
own 200 seat rows because seat A7 can be booked on Friday and free on Saturday. Creating a
show with 5,000 seats = 5,000 inserts in one transaction (the batching topic of 4c/4d).

**Analogy:** venue = theatre building with its seating chart; event = the play;
show = "this play, in this theatre, Friday 7 pm"; show_seats = the tickets printed for Friday.

**Interview line:** "Venue and its sections are an aggregate. Events are independent of
place. A show joins one event to one venue at one time, and creating a show materialises
one seat row per physical seat from the venue's sections, priced from the show's tier prices."

## Q17. Build step 2 of 4b in detail: EventService, exceptions, 412 handler (2026-12-21)

### 17.1 Where this step sits

```
HTTP PUT /events/{id}  If-Match: "3"           (Build 3: controller)
   │  controller: caller = Caller(jwt.sub, hasRole ADMIN), "3" → 3L, body → EventDetailsCommand
   ▼
EventService.update(id, command, 3L, caller)   (Build 2: THIS STEP)
   1. loadForChange: findById + (admin || isOwnedBy)  → else EventNotFoundException   404
   2. expectedVersion == null                         → PreconditionRequiredException 428
   3. event.getVersion() != expectedVersion           → EventVersionMismatchException 412
   4. event.updateDetails(...) throws IllegalEventState → EventStateInvalidException  409
   5. events.flush(): UPDATE ... SET version=4 WHERE id=? AND version=3
        0 rows (someone won the race) → ObjectOptimisticLockingFailureException → 412 (handler)
   6. EventView.from(event): version is now 4 → controller sends ETag "4"
   ▼
GlobalExceptionHandler turns every ApiException into a ProblemDetail (status + code)
```

### 17.2 File by file

| File | What | Why |
|---|---|---|
| `Caller` record | who is calling: userId + admin flag | the service must not read the JWT (that is web/security); the controller translates the token into plain data |
| `EventDetailsCommand` | title, description, category | create and update take the same fields; client cannot send id, status, organizerId |
| `EventView` | id, organizerId, title, description, category, status, version | entities never leave the module (SPEC 0.6); version feeds the ETag |
| `EventNotFoundException` | 404 NOT_FOUND | same for "missing" and "someone else's" (ADR-008) |
| `PreconditionRequiredException` | 428 PRECONDITION_REQUIRED | PUT without If-Match: refuse blind overwrites (RFC 6585) |
| `EventVersionMismatchException` | 412 CONFLICT_VERSION | If-Match is not the current version (RFC 9110) |
| `EventStateInvalidException` | 409 EVENT_STATE_INVALID | translates the domain's `IllegalEventStateException`; domain stays HTTP-free |
| `GlobalExceptionHandler` + 1 method | `ObjectOptimisticLockingFailureException` → 412 | the race that slips past step 3 is caught by the database |
| `EventService` | the 3 write use cases | transaction boundary, ownership, preconditions |

### 17.3 Two checks for the same thing: why both?

- **Step 3 (our compare)** catches the common case: the client's form is old. Cheap, clear message.
- **Step 5 (`@Version` in the UPDATE)** catches the race: two requests both read version 3
  at the same millisecond, both pass step 3, only one UPDATE matches `version = 3`.
  Without step 5 the second would silently overwrite the first (lost update).

### 17.4 Why `events.flush()` before building the view

Dirty checking writes the UPDATE only at commit, i.e. **after** the method returns. The
version is raised by Hibernate during that flush. If we built the view before flushing, the
view would still say version 3 and the client would get ETag "3" for data that is version 4;
its next PUT would then get a false 412. `flush()` sends the UPDATE now (still inside the
transaction, still rolled back on error), so `getVersion()` already returns 4.
Bonus: a lost race now fails inside the service call, through the repository proxy, which
translates Hibernate's exception into Spring's `ObjectOptimisticLockingFailureException`.

### 17.5 Why `findById(...).filter(owner or admin)` instead of a 403

The filter makes "not yours" look exactly like "does not exist": both are an empty Optional
→ the same 404 body. An attacker probing random ids learns nothing (IDOR, ADR-008).

### 17.6 Check questions
1. Why does `update` check `expectedVersion` itself when `@Version` would catch it anyway?
2. What would the client see if we removed `events.flush()`?
3. Why does the service take a `Caller` and not a `Jwt`?
4. Order: an unknown id with no If-Match. Which status, and why that one first?

### 17.7 Interview line
"Updates are guarded twice: the service compares If-Match with the loaded version for a
clear 412, and `@Version` makes the UPDATE conditional, so a race between two requests that
both passed the check still cannot lose an update. I flush before building the response so
the ETag carries the new version."

## Q18. What is EventView and what does its code do? (2026-12-21)

**Question:** "I have a doubt in the EventView file: what are we doing, what is the code in it?"

### 18.1 One sentence
`EventView` is a **read-only copy of the facts of one Event**, made inside the service, so
that the controller can answer the client **without ever touching the entity**.

### 18.2 The code, part by part

| Code | Meaning |
|---|---|
| `public record EventView(UUID id, ... long version)` | a Java **record**: a class that only holds data. Java writes the constructor, the getters `id()`, `title()` ..., `equals`, `hashCode`, `toString` for you. Fields are final: it cannot be changed after creation |
| the 7 components | exactly what the client may see, plus `version` for the ETag header |
| `static EventView from(Event event)` | a **factory method**: "give me an Event, I give you its view". It calls each getter of the entity and passes the values to the record's constructor |
| no `public` on `from` | package-private: only the application package (the service) may build views from entities |

### 18.3 Where it sits

```
DB row ──Hibernate──► Event (entity: managed, has rules, can change, lives in the transaction)
                         │  EventView.from(event)   ← inside EventService, inside @Transactional
                         ▼
                      EventView (record: plain, frozen copy)
                         │  returned by the service
                         ▼
          controller: body = fields, header ETag = "\"" + view.version() + "\""
                         ▼
                      JSON to the client
```

### 18.4 Why not just return the Event

| Returning the entity | Problem |
|---|---|
| Jackson calls every getter | lazy fields after the transaction → `LazyInitializationException` (open-in-view is false) |
| the controller holds a managed object | it could call `publish()` outside the service, skipping ownership checks |
| JSON = table columns | renaming a column changes the public API; internal fields leak |
| SPEC 0.6 | "Entities never leave the module and are never returned from controllers" |

Same pattern as `VenueView.from(venue)` in 4a.

### 18.5 Analogy
The Event is the original file in the office cabinet (only clerks may edit it). EventView is
a **photocopy** handed over the counter: the customer can read it, not change the original.

### 18.6 Interview line
"Services return immutable view records built inside the transaction, never entities. That
keeps lazy loading, domain rules and the table layout inside the module, and gives the API
a stable shape."

## Q19. Build step 3 of 4b in detail: EventRequest and EventController (2026-12-22)

### 19.1 The 4 endpoints

| Call | Role check | Service | Success |
|---|---|---|---|
| `POST /api/v1/events` | ORGANIZER or ADMIN, else 403 | `create(command, jwt.sub)` | 201, `Location`, `ETag: "0"` |
| `PUT /api/v1/events/{id}` + `If-Match: "3"` | same | `update(id, command, 3L, caller)` | 200, `ETag: "4"` |
| `POST /api/v1/events/{id}/publish` | same | `publish(id, caller)` | 200, new ETag |
| `POST /api/v1/events/{id}/cancel` | same | `cancel(id, caller)` | 200, new ETag |

No `SecurityConfig` change: `anyRequest().authenticated()` already gives 401 without a token.

### 19.2 What happens on one PUT, in order

```
1. Security filter: no/invalid token → 401
2. @PreAuthorize("hasAnyRole('ORGANIZER','ADMIN')") → USER only → 403
3. {id} not a UUID → MethodArgumentTypeMismatchException → 400
4. @Valid @RequestBody EventRequest → blank title, unknown category ... → 400
5. controller: Caller from JWT; If-Match "3" → 3L (missing → null, garbage → -1)
6. service: 404 → 428 → 412 → 409 → flush (race → 412)
7. controller: ResponseEntity.ok().eTag("\"4\"").body(view)
```

### 19.3 File by file

| File | What | Why |
|---|---|---|
| `EventRequest` | title `@NotBlank @Size(max=200)`, description `@NotBlank @Size(max=5000)`, category `@NotNull` | one DTO for create and update (same fields). No id/status/organizerId fields: Jackson ignores them (mass assignment, SPEC 7.4). 200 = V7 column length; description is `text`, so validation sets the cap |
| `EventController` | maps HTTP ↔ service | the only place that knows about headers, JWT and status codes |

### 19.4 Three details worth explaining in an interview

1. **Caller from the token, never from the body.** `jwt.getSubject()` is the user id
   (signed by us); ADMIN comes from the `ROLE_ADMIN` authority that `SecurityConfig`
   builds from the token's `roles` claim.
2. **ETag format.** A strong ETag is a quoted string: `"4"`. The controller adds the quotes
   when sending and strips them when reading If-Match. Anything that is not `"<number>"`
   (e.g. `W/"4"`, `abc`) can never match a real version, so it becomes `-1` → 412. We do not
   throw in the controller, so the order "404 before 412" still holds.
3. **201 + Location.** HTTP says a 201 should tell where the new resource lives:
   `Location: /api/v1/events/{id}`.

### 19.5 Check questions
1. A plain USER sends PUT to a random id. 403 or 404, and why?
2. Why does `parseIfMatch` return -1 for garbage instead of throwing 412 right away?
3. Where do `id`, `status` and `organizerId` from the JSON body go?

### 19.6 Interview line
"The controller is thin: it turns the token into a Caller, the If-Match header into an
expected version, and the view's version back into an ETag. Every rule lives in the
service or the entity."

## Q20. What is `ResponseEntity.created(URI.create(...))`? Built in or ours? (2026-12-22)

**Question:** "What is URI.create, is it inbuilt or did we create it? What is it for?"

Both parts are **built in**; we wrote neither.

| Piece | From | What it does |
|---|---|---|
| `URI` | Java itself, `java.net.URI` (JDK) | an object for a web address. `URI.create("/api/v1/events/abc")` checks the text is a valid address and wraps it |
| `ResponseEntity.created(uri)` | Spring, `org.springframework.http.ResponseEntity` | starts a response with status **201 Created** and header **`Location: <uri>`** |
| `.eTag(String)` | Spring | adds header `ETag: "0"`; needs a **String**, so we pass `etag(view)`, not `view` |
| `.body(view)` | Spring | the JSON body; ends the builder chain |

Resulting response:
```
HTTP/1.1 201 Created
Location: /api/v1/events/7f3c...
ETag: "0"
Content-Type: application/json

{"id":"7f3c...","status":"DRAFT", ...}
```

**Why Location:** HTTP (RFC 9110) says a 201 should say where the new thing lives, so the
client can GET it later without building the URL itself. Industry standard for POST-create.

**Why `URI` and not a plain String:** `created(...)` only accepts a `URI`, so a malformed
address fails at once on our side instead of being sent to clients.

**Builder pattern:** `ResponseEntity.created(..).eTag(..).body(..)` is a chain: each call adds
one part and returns the builder; `.body(..)` finishes it. Same idea as `ResponseEntity.ok()`.

Mistake seen: `.eTag(view)` does not compile, because `eTag` wants a String; use `.eTag(etag(view))`.

## Q21. What does `@RequestHeader(value = "If-Match", required = false) String ifMatch` do? (2026-12-22)

It tells Spring: "before calling this method, read the HTTP header named `If-Match` from the
request and pass its text into the parameter `ifMatch`." Built into Spring MVC.

| Part | Meaning |
|---|---|
| `@RequestHeader` | take this parameter's value from a request **header** (like `@PathVariable` takes it from the URL, `@RequestBody` from the JSON body) |
| `value = "If-Match"` | which header; names are case-insensitive (`if-match` works too) |
| `required = false` | if the header is missing, pass `null` instead of failing |
| `String ifMatch` | gets the raw text, quotes included: `"3"` |

| Request | `ifMatch` | What happens next |
|---|---|---|
| `If-Match: "3"` | `"\"3\""` | parseIfMatch → 3L → service compares |
| no header | `null` | parseIfMatch → null → service: **428** |
| `If-Match: abc` | `"abc"` | parseIfMatch → -1L → service: **412** |

**Why `required = false` matters:** the default is `required = true`. Then a missing header
makes Spring itself throw `MissingRequestHeaderException` → **400**, before our method runs.
The service would never get to answer **428 PRECONDITION_REQUIRED**, and the test
`should_return428AndChangeNothing_when_ifMatchIsMissing` would fail. We want the decision
"missing precondition" made by our code, with our status and error code (ADR-011).

## Q22. Part 4c EXPLAIN: shows, pricing and seats in one transaction (2026-12-22)

### 22.1 What 4c builds
`POST /api/v1/events/{id}/shows` (owner or ADMIN) with body
`{venueId, startsAt, endsAt, salesOpenAt, prices: [{tier, priceMinor, currency}]}` creates, in **one
transaction**: 1 `shows` row + 1 `show_pricing` row per tier + 1 `show_seats` row per physical seat.
`GET /api/v1/events/{id}/shows` (public) lists them.

```
EventService/ShowService (catalog, @Transactional)  ─── one DB transaction ───────────────┐
  1. load event (owner/admin, not CANCELLED)                                               │
  2. load venue + sections                                                                 │
  3. INSERT shows (1 row), INSERT show_pricing (1 per tier)                                │
  4. seatInventory.generateSeats(showId, blocks)   ── booking module, Propagation.MANDATORY│
        for each section: rows A, B, C ... × seats 1..N → INSERT show_seats                │
  5. commit: all rows or none                                                              │
└──────────────────────────────────────────────────────────────────────────────────────────┘
```

### 22.2 Example: why 5,000 rows
Venue: Gold 10 rows × 20 = 200, Silver 40 × 50 = 2,000, General 70 × 40 = 2,800 → **5,000 seats**.
One show = 5,000 INSERTs. SPEC: "well under a second".

### 22.3 Why 5,000 INSERTs are slow by default: round trips
Default Hibernate sends each INSERT on its own: 5,000 network round trips to Postgres.
Analogy: carrying 5,000 letters to the post office one at a time vs one sack of 50.

| Setting | Effect |
|---|---|
| `hibernate.jdbc.batch_size: 50` | JDBC groups 50 INSERTs per round trip → ~100 trips |
| `hibernate.order_inserts: true` | sorts INSERTs by table, so seats aren't split into tiny batches by interleaved show/pricing inserts |
| Postgres `reWriteBatchedInserts=true` | driver rewrites a batch into one multi-row `INSERT ... VALUES (...), (...)` |
| ids made in Java (UUID) | required: with IDENTITY ids Hibernate must INSERT each row immediately to learn its id, so it cannot batch (4a Q1) |

4d's drill measures it: 10,000 seats with defaults vs with these settings; record both numbers.

### 22.4 Why one transaction (ADR-009)
A show without all its seats is a broken product: seats that should exist cannot be sold, or a
show appears on sale with half a hall. The catalog transaction wraps the booking call;
`Propagation.MANDATORY` makes `generateSeats` fail if someone calls it without a transaction.

### 22.5 Modelling choices
| Thing | Choice | Why |
|---|---|---|
| Show ↔ Event, Show ↔ Venue | `Show` is its own aggregate, holds `eventId` and `venueId`; DB FKs (same module) | an event can have hundreds of shows; loading them all to add one is wasteful. Aggregates reference each other by id |
| show_pricing | value objects inside Show (`@ElementCollection`, PK show_id + tier) | a price has no identity or life of its own |
| show_seats | entity in `booking.internal`, written only via `SeatInventory`; **no FK** to shows | different module (SPEC 5.1, 0.6); integrity comes from the single transaction |
| Seat price | copied onto each seat from the section's tier at creation | booking (P1-T7) must not call catalog for prices (avoids a cycle, ADR-009) |
| Row labels | A..Z, then AA, AB ... (spreadsheet style) | what real halls print |

### 22.6 Check questions
1. Why can't Hibernate batch INSERTs when the id is generated by the database (IDENTITY)?
2. If seat generation fails at seat 3,001 of 5,000, what is in the database afterwards, and why?

## Q23. Part 4c decisions and failing tests (2026-12-22)

### 23.1 Check answers (Q22.6)
| # | Learner | Grade | Interview add-on |
|---|---|---|---|
| 1 | IDENTITY: Hibernate needs the DB id right after each INSERT | correct | `persist()` must put the entity in the persistence context, keyed by id → INSERT runs at persist time, never queued → nothing to batch |
| 2 | transaction cancelled, operation reverted | correct | say "rolled back": **zero** rows (no show, no prices, no seats). Only if the exception LEAVES the `@Transactional` method; catching it inside would commit the 3,000 seats |

### 23.2 Decisions (learner: "go with recommendations") → ADR-012
Times: startsAt future, endsAt > startsAt, salesOpenAt <= startsAt → 400. Prices: exactly the
venue's tiers, once each, > 0, one 3-letter currency → 400. CANCELLED event → 409. Unknown venue → 400
VENUE_NOT_FOUND. Not owner → 404. New show SCHEDULED. 201 + Location `/api/v1/shows/{id}` + seatCount.
GET shows → P1-T5. Batching on in application.yml (batch_size 50, order_inserts, reWriteBatchedInserts).

### 23.3 The failing tests and what each proves

| File | Tests | Proves |
|---|---|---|
| `catalog/internal/domain/ShowTest` | 14 unit | `Show.schedule(...)` rules: times, prices, currency; read-only price list; `priceOf`, `pricedTiers` |
| `catalog/internal/domain/EventTest` | +2 unit | `ensureAcceptsShows()`: DRAFT/PUBLISHED ok, CANCELLED throws |
| `booking/internal/domain/RowLabelsTest` | 10 unit | 0→A, 25→Z, 26→AA, 701→ZZ, 702→AAA, negative rejected |
| `booking/SeatInventoryIntegrationTest` | 5 DB | facade writes every seat AVAILABLE, version 0, with its price; **MANDATORY**: no transaction → `IllegalTransactionStateException`; caller rollback → 0 seats; V9 UNIQUE and CHECK |
| `catalog/ShowIntegrationTest` | 24 HTTP | happy path (labels, prices per section, Location); **5,000 seats < 1 s** with per-section counts 200/2,000/2,800; admin; mass assignment; 403/404/409/400 cases; V8 constraints (status CHECK, ends > starts CHECK, price > 0 CHECK, FK to events) |
| `catalog/ShowCreationRollbackIntegrationTest` | 1 HTTP | `@MockitoBean SeatInventory` throws → 500 and **no show, no prices** (the other half of "one transaction"); own Spring context because a bean differs |
| `RoleMatrixIntegrationTest` | +4 | SCHEDULE_SHOW 401/403/404/404 (valid body, so the missing event decides) |
| `FlywayMigrationIntegrationTest` | changed | migrations 1-9 (V8 shows + show_pricing, V9 show_seats) |

### 23.4 Two test ideas worth explaining
- **Rollback proven from both sides.** SeatInventory test: seats written, caller throws → 0 seats.
  Rollback test: seats throw → 0 shows/prices. Together: neither half can survive alone.
- **Timing test with a warm-up.** The first request pays for JIT compilation, connection pool
  and Hibernate caches; one small show first, then time only the 5,000-seat one.

## Q24. Build step 1 of 4c in detail: migrations, Show, ShowPrice, RowLabels (2026-12-23)

### 24.1 Files
| File | Module | What | Why |
|---|---|---|---|
| `V8__shows.sql` | catalog | `shows` (FK → events, venues; CHECK status; CHECK ends > starts and sales <= starts) + `show_pricing` (PK show_id + tier; CHECK price > 0) | same module → real FKs; DB is the last line of defence |
| `V9__show_seats.sql` | booking | `show_seats`, UNIQUE (show, section, row, seat), CHECK status/seat/price, **no FK** to shows | different module (SPEC 0.6); the single transaction keeps it consistent (ADR-009) |
| `ShowStatus` | catalog | SCHEDULED, ON_SALE, CANCELLED, COMPLETED | SPEC 5.1 |
| `ShowPrice` | catalog | `@Embeddable record` (tier, priceMinor, currency) | a value object: no id, equal when all values are equal |
| `InvalidShowException` | catalog | domain exception | service turns it into 400 (Build 3) |
| `Show` | catalog | entity + `schedule(...)` factory with the rules | rich domain model, like `Event` |
| `Event.ensureAcceptsShows()` | catalog | throws if CANCELLED | the event owns its own state rules |
| `RowLabels` | booking | 0→A … 25→Z, 26→AA | pure function, unit-tested |
| `SeatBlock`, `SeatInventory` | booking (public API) | record + interface (ADR-009) | the tests already import them; implementation comes in Build 2 |

### 24.2 `@ElementCollection` for prices
```
shows                 show_pricing
id  ◄──────────────── show_id  (PK part 1, FK)
                      price_tier (PK part 2)
                      price_minor, currency
```
`@ElementCollection` + `@CollectionTable(name = "show_pricing", joinColumns = show_id)` tells
Hibernate: "these rows belong to the show and have no identity of their own". Saving the show
saves them; there is no repository for prices. A `Set` (not `List`) because the PK
(show_id, tier) makes them unique anyway, and Hibernate handles a Set of element values more
efficiently (a List without an order column is a "bag": any change deletes and re-inserts all).
Compare: `VenueSection` is an **entity** (has an id, can be removed on its own) → `@OneToMany`.

### 24.3 Why Show holds `eventId` / `venueId` and not `@ManyToOne Event`
An aggregate references other aggregates **by id** (DDD rule). Show changes on its own (status,
times, later its own version); loading it must not drag the event in. The DB still has the FK
because both tables are in the catalog module.

### 24.4 RowLabels: bijective base 26
Normal base 26 has a digit for zero; row labels do not (there is no "row 0", after Z comes AA,
not BA). Trick: work with `n = index + 1` and use `(n - 1) % 26` for each letter, `(n - 1) / 26`
for the rest. Same algorithm as spreadsheet column names.

| index | n | letters (right to left) | label |
|---|---|---|---|
| 0 | 1 | (0)→A | A |
| 26 | 27 | (26%26=0)→A, then n=1 → A | AA |
| 701 | 702 | (701%26=25)→Z, n=26 → Z | ZZ |
| 702 | 703 | 0→A, n=27 → 0→A, n=1 → A | AAA |

### 24.5 Check questions
1. Why does `show_pricing` have no `id` column and no repository?
2. Why no FK from `show_seats.show_id` to `shows.id`, and what keeps them consistent?
3. What is the label of row index 52, and why?

## Q25. Build step 2 of 4c in detail: the booking facade and batching (2026-12-26)

### 25.1 Files
| File | What | Why |
|---|---|---|
| `booking/internal/domain/SeatStatus` | AVAILABLE, HELD, BOOKED | V9 CHECK; HELD/BOOKED used from P1-T7 |
| `booking/internal/domain/ShowSeat` | entity for one seat; `available(...)` factory; `@Version` | id made in Java → batchable; version for the seat-locking ladder in P1-T7 |
| `booking/internal/application/JpaSeatInventory` | implements `SeatInventory`; `@Transactional(MANDATORY)`; triple loop; `entityManager.persist` per seat; `flush()` at the end | the only writer of `show_seats` (ADR-009) |
| `application.yml` | `hibernate.jdbc.batch_size: 50`, `hibernate.order_inserts: true`, Hikari `reWriteBatchedInserts: true` | 5,000 INSERTs in ~100 round trips, each rewritten to one multi-row INSERT |

`hold_booking_id` / `hold_expires_at` are not mapped yet: `ddl-auto: validate` only checks columns
that ARE mapped; P1-T7 adds them. No `ShowSeatRepository` yet: nothing reads seats until P1-T6.

### 25.2 The trap: Spring Data `save()` on an entity with its own id
`repository.save(x)` asks "is x new?". With an id set in Java and a **primitive** `long version`,
Spring Data cannot tell (id is not null, version 0 is not null) and assumes **not new** →
`merge()` → a **SELECT per entity** to look for the existing row, then the INSERT.
5,000 seats = 5,000 extra SELECTs, and batching of the SELECTs is impossible.

| Way to save | SQL for one new seat |
|---|---|
| `repository.save(seat)` (assigned id, primitive version) | SELECT … WHERE id = ?  then INSERT |
| `entityManager.persist(seat)` | INSERT only (queued for the batch) |

So the facade calls `persist` directly. Other fixes exist: `Long version` (null = new) or
implementing `Persistable<UUID>` with an `isNew()` flag. (4a/4b's single `save()` calls pay one
extra SELECT; harmless for one row, fatal for 5,000.)

### 25.3 What happens on one call
```
caller's transaction (catalog, Build 3) is open
generateSeats(showId, [Gold 10x20, Silver 40x50, General 70x40])
  MANDATORY: is a transaction active?  no → IllegalTransactionStateException
  for each block → for row 0..rows-1 (label A, B, …) → for seat 1..N:
      persist(ShowSeat.available(...))     → queued in the persistence context, no SQL yet
  flush():
      order_inserts groups the INSERTs by table
      batch_size 50 → 100 JDBC batches
      reWriteBatchedInserts → each batch becomes INSERT … VALUES (…),(…),… (one statement)
      a UNIQUE/CHECK violation surfaces HERE, inside the facade call
return 5000
caller commits (or rolls back: then none of the 5,000 rows exist)
```

### 25.4 Why `flush()` at the end, and why no `clear()`
- `flush()` makes the INSERTs run inside `generateSeats`, so errors point at the seat code and the
  rollback test really rolls back written rows (not just queued ones).
- `clear()` every batch is the usual advice for **huge** imports (memory), but here the persistence
  context is shared with the catalog's `Show`; clearing would detach it. 5,000 small entities are
  fine in memory. At 1 million rows (P1-T12 seed) we would use a separate approach.

### 25.5 Check questions
1. Why does `repository.save()` cost an extra SELECT for a `ShowSeat`, and `persist()` not?
2. What do `batch_size`, `order_inserts` and `reWriteBatchedInserts` each change?
3. What exactly happens if `generateSeats` is called from a method without `@Transactional`?

## Q26. "I am confused by JpaSeatInventory" — the file explained slowly (2026-12-26)

**Question:** "Check all the files, also I am a lot confused in this file: JpaSeatInventory."

### 26.1 Its job in one sentence
Given a show id and its sections, **create one database row for every seat**, inside the
transaction that is already creating the show.

### 26.2 Analogy: printing tickets for one evening
The theatre (catalog) says: "Friday's show, Gold has 10 rows × 20 seats at ₹9,000, Silver
40 × 50 at ₹3,000." The ticket printer (JpaSeatInventory) prints one ticket per seat: Gold A1,
Gold A2 … Gold J20, Silver A1 … It refuses to work unless the theatre's order book is open
(the transaction), so either the whole evening is printed with the show, or nothing.

### 26.3 Why there are THREE names for one thing
| Name | Kind | Where | Who sees it |
|---|---|---|---|
| `SeatInventory` | interface ("what") | `com.ticketing.booking` (public) | catalog calls this |
| `JpaSeatInventory` | class ("how", using JPA) | `booking.internal.application` | nobody outside booking |
| `SeatBlock` | record (input data) | `com.ticketing.booking` (public) | catalog builds these |

Catalog only knows the interface. Spring finds the one class that implements it (`@Service`) and
injects it. Like a power socket: catalog plugs into the socket shape; what is behind the wall can
change (JPA today, plain JDBC or a remote call later) without catalog changing.
"Jpa" in the name = "the JPA-based implementation".

### 26.4 Line by line
| Line | Meaning |
|---|---|
| `@Service` | Spring makes ONE object of this class at startup and hands it to whoever asks for a `SeatInventory` |
| `class JpaSeatInventory` (no `public`) | only visible in its package: nobody can use it by its class name, only via the interface |
| `implements SeatInventory` | promises to provide `generateSeats(showId, blocks)` |
| `EntityManager entityManager` | Hibernate's "workbench": `persist`, `flush`, `find`. Spring passes it into the constructor |
| `@Transactional(propagation = MANDATORY)` | "I must run inside an EXISTING transaction". None → `IllegalTransactionStateException`, nothing written. (Default `REQUIRED` would quietly start its OWN transaction and commit seats without a show) |
| `for (SeatBlock block : blocks)` | each section: Gold, Silver, … |
| `for (int row = 0; row < block.rowCount(); row++)` | each row; index 0, 1, 2 … |
| `RowLabels.of(row)` | 0 → "A", 1 → "B", 26 → "AA" |
| `for (int seat = 1; seat <= block.seatsPerRow(); seat++)` | each seat in the row, numbered from **1** (halls have no seat 0) |
| `ShowSeat.available(...)` | builds one seat object in memory: new UUID, status AVAILABLE, the block's price |
| `entityManager.persist(seat)` | "this is NEW, insert it": queued, no SQL yet |
| `created++` | counts seats, returned to the caller |
| `entityManager.flush()` | NOW send all queued INSERTs to Postgres, 50 per batch |
| `return created` | e.g. 5,000 |

### 26.5 Walk-through with the test data
Blocks: Stalls 2 × 3 at 150000, Balcony 1 × 4 at 300000.
```
block Stalls:  row 0 → "A": seats 1,2,3   → Stalls-A1, A2, A3
               row 1 → "B": seats 1,2,3   → Stalls-B1, B2, B3
block Balcony: row 0 → "A": seats 1,2,3,4 → Balcony-A1, A2, A3, A4
created = 10 → flush → 10 rows (one batch) → return 10
```
Outer loop × middle loop × inner loop = sections × rows × seats = the SPEC's seat count rule.

### 26.6 The two ideas that matter in an interview
1. **MANDATORY** ties seats to the caller's transaction: show + prices + seats are all or nothing.
2. **persist, not save**: with ids made in Java, `save()` would SELECT every seat first (Q25.2).

### 26.7 Check run (Claude, 2026-12-26)
SeatInventoryIntegrationTest 5/5, ShowTest 14, RowLabelsTest 10, Flyway 1, ModuleBoundary 2 → 32/32.

## Q27. Build step 3 of 4c in detail: ShowService, request DTO, controller (2026-12-26)

### 27.1 Files
| File | Layer | What |
|---|---|---|
| `infra/ShowRepository` | infra | Spring Data for `Show` |
| `application/ScheduleShowCommand` | application | venueId, 3 instants, `List<ShowPrice>` |
| `application/ShowView` | application | id, eventId, venueId, times, status, venue timezone, prices, seatCount |
| `application/VenueNotFoundException` | application | 400 VENUE_NOT_FOUND |
| `application/ShowRequestInvalidException` | application | 400 VALIDATION_FAILED (wraps `InvalidShowException` and the tier check) |
| `application/ShowService` | application | the use case, one `@Transactional` method |
| `api/ScheduleShowRequest` | api | JSON body + Bean Validation; `toCommand()` |
| `api/Callers` | api | `Caller` from the JWT, shared by EventController and ShowController |
| `api/ShowController` | api | `POST /api/v1/events/{eventId}/shows` → 201 + Location |
| `EventController` | api | its private `caller(...)` replaced by `Callers.of(...)` |

### 27.2 The order of checks in `ShowService.schedule`, and why
```
@Transactional starts
1. event = findById + (admin || owner)     else 404 NOT_FOUND           (ADR-008: hide others' events)
2. event.ensureAcceptsShows()              else 409 EVENT_STATE_INVALID
3. venue = findById(venueId)               else 400 VENUE_NOT_FOUND
4. Show.schedule(...)                      InvalidShowException → 400 VALIDATION_FAILED
5. show tiers == venue tiers?              else 400 VALIDATION_FAILED
6. shows.save(show)                        (queued; 1 SELECT because of merge, see below)
7. blocks = each section → SeatBlock(name, rows, seats, price of its tier)
8. seatInventory.generateSeats(...)        MANDATORY joins THIS transaction; flush → all INSERTs
9. ShowView.from(saved, venue timezone, seatCount)
commit  (any exception above → rollback: no show, no prices, no seats)
```
Event first (404) before anything about the body: someone else's event must look missing no
matter what the body says. Bean Validation (nulls, lowercase currency) runs even earlier, in the
controller, before the service is called.

### 27.3 `shows.save(show)` returns a DIFFERENT object
`Show` has an id made in Java and a primitive version, so `save()` → `merge()` → 1 SELECT, and
merge returns a new **managed copy**; the object we passed in stays unmanaged. So:
`Show saved = shows.save(show);` and use `saved` afterwards. One SELECT for one show is fine;
for 5,000 seats it was not (Q25.2).

### 27.4 Why seats get the price from the show, per section
`priceOf(section.getPriceTier())`: the venue says which tier a section is, the show says what that
tier costs tonight. The seat stores the resulting number, so booking never needs catalog (ADR-009).

### 27.5 Check questions
1. Why is the event loaded and ownership checked before the venue is looked up?
2. What does `ShowCreationRollbackIntegrationTest` prove that `SeatInventoryIntegrationTest` does not?
3. Why must the service use the object returned by `shows.save(show)`?

## Q28. Part 4d: the batching break-it drill (2026-12-26)

### 28.1 What the drill does
`booking/SeatBatchingDrillTest` (skipped unless `-Ddrill=true`) calls `SeatInventory.generateSeats`
for **10,000 seats** (1 block, 100 rows x 100 seats) inside one transaction, after a 100-seat
warm-up, and prints one line:
`DRILL seats=10000 batch_size=… order_inserts=… reWriteBatchedInserts=… time=… ms statementsPrepared=…`

Run A switches batching OFF from the command line (`-Dspring...=…` overrides application.yml,
because command-line/system properties win over application.yml in Spring's property order).
Run B uses application.yml as is (ON).

### 28.2 What `statementsPrepared` means
Hibernate's `Statistics.getPrepareStatementCount()`: how many JDBC statements it prepared.
- No batching: one `INSERT` per seat → about **10,000**.
- `batch_size 50`: **1** (measured). My prediction of ~200 was wrong: the INSERT text is the same for
  every seat, so Hibernate prepares it ONCE and reuses it for all 200 batches
  (`addBatch()` 50 times, `executeBatch()`, repeat). "Prepared" ≠ "round trips": run B still made
  ~200 round trips, run A made 10,000.
With `reWriteBatchedInserts` the driver additionally turns each batch into ONE multi-row
`INSERT … VALUES (…),(…)…`, which Postgres parses and executes once.

### 28.3 Results (fill in from the learner's runs)
| Run | batch_size | order_inserts | reWrite | time (ms) | statements |
|---|---|---|---|---|---|
| A default (off) | 0 | false | false | **10,763** | **10,000** |
| B batched (on) | 50 | true | true | **1,537** | **1** |

Learner runs 2026-12-26 (Docker Desktop on Windows, Testcontainers Postgres 18). **7x faster.**

### 28.4 Prediction asked before running
How many times faster will B be, and why not "50 times"?

### 28.5 Reading the numbers
| | Run A (off) | Run B (on) |
|---|---|---|
| Round trips to Postgres | 10,000 | ~200 (batches of 50) |
| Per seat | ~1.08 ms | ~0.15 ms |
| Statements Postgres parses and plans | 10,000 | ~200 (each batch rewritten to one multi-row INSERT) |

**Run A** is ~1 ms per seat = one network round trip each (Java → Docker Desktop's VM → Postgres
→ back). The work per row is tiny; waiting is everything.

**Why 7x and not 50x:** batching removes the *waiting*, not the *work*. What every seat still costs:
1. Java: build the object, new UUID, register it in the persistence context.
2. Hibernate at flush: walk all 10,000 managed entities (dirty checking), bind 9 parameters each.
3. Postgres: write the row, update the primary-key index AND the UNIQUE (show, section, row, seat)
   index, write the WAL (the crash-safety log).
Once round trips are gone, these dominate (Amdahl's law: speeding up one part only helps as much as
that part's share of the total).

**Interview line:** "10,000 seats took 10.8 s one INSERT at a time and 1.5 s with JDBC batching of
50 plus reWriteBatchedInserts: 7x, because batching removes round trips, not per-row work. For
bigger imports the next steps are a StatelessSession or JdbcTemplate.batchUpdate (no persistence
context), and Postgres COPY for millions of rows."

### 28.6 Prediction
The learner ran without writing a prediction first (allowed; next drill: predict first).

## Q29. P1-T4 quiz (2026-12-26)

Six interview-style questions on the whole task. Learner answers in own words; grading and
interview add-ons recorded below.

1. An organizer loads an event, changes the title and the service never calls `save()`. Why is the
   change still written, and what exact SQL does Hibernate send?
2. Two organizers edit the same event at the same time from version 3. Walk through what each one
   gets back, and which two guards make sure no change is lost.
3. Why can't Hibernate batch INSERTs with IDENTITY ids, and what did we do instead? What did the
   drill measure, and why was it 7x and not 50x?
4. Why is `show_seats` in the booking module with no foreign key to `shows`, and how do we still
   guarantee there is never a show without its seats?
5. Organizer Bob sends `POST /events/{alice's event}/shows`. What status does he get, why that one
   and not 403, and where in the code is it decided?
6. Venue sections use `@OneToMany` + cascade + orphanRemoval, but shows store `eventId` instead of
   being a list inside `Event`. Why the different choice?

### 29.1 Model answers (written by Claude at the learner's request, 2026-12-26)

The learner asked for the answers instead of answering. All six go to the review queue: re-answer
them from memory before the P1-T4 PR is forgotten (and before interviews).

**1. Dirty checking.**
`EventService.update` loads the event with `findById`, so it is **managed**: it sits in the
persistence context, and Hibernate keeps a snapshot of the values it loaded. At flush (our
explicit `events.flush()`, or commit) Hibernate compares each managed entity with its snapshot;
the title differs, so it writes it. `save()` is only needed for NEW objects.
SQL: `UPDATE events SET category = ?, created_at = ?, description = ?, organizer_id = ?, status = ?,
title = ?, updated_at = ?, version = 4 WHERE id = ? AND version = 3`. By default Hibernate writes
ALL mapped columns, not only the changed one (`@DynamicUpdate` would change that); the version is
raised by one, and the old version is in the WHERE because of `@Version`.

**2. Lost update.**
Both loaded version 3, so both send `If-Match: "3"`.
- Alice's PUT arrives first: the service sees version 3 = 3, changes the title, flushes
  `… WHERE version = 3` → 1 row → **200, ETag "4"**.
- Bob's PUT: the event is now version 4, `If-Match "3"` ≠ 4 → **412 CONFLICT_VERSION**; he must
  reload (gets "4" and Alice's title) and redo his edit. A missing If-Match would be 428.
Guard 1: the **If-Match compare** in the service (clear 412 for a stale form).
Guard 2: **`@Version`** in the UPDATE (`WHERE version = 3`): if both requests pass guard 1 at the
same millisecond, only one UPDATE matches a row; the other gets 0 rows →
`ObjectOptimisticLockingFailureException` → our handler → 412. Without guards, Bob's write would
silently overwrite Alice's: a lost update.

**3. Batching.**
With IDENTITY the database makes the id during the INSERT. `persist()` must put the entity in the
persistence context, which is keyed by id, so Hibernate has to run the INSERT immediately to learn
it; nothing is ever queued, so there is nothing to batch. We make UUIDs in Java (`UUID.randomUUID()`
in the factory), so the id exists before any SQL, and we turned on `batch_size: 50`,
`order_inserts`, `reWriteBatchedInserts`, and call `persist()` (not `save()`, which would SELECT
each row first).
Drill, 10,000 seats: **10,763 ms, 10,000 statements** without batching; **1,537 ms, 1 prepared
statement (~200 round trips)** with it. **7x, not 50x**, because batching removes the round trips
(the waiting), not the per-row work: Java objects and dirty checking at flush, binding values, and
in Postgres the row, two index updates (PK and UNIQUE) and the WAL for every seat (Amdahl's law).

**4. Across modules.**
Seats are what booking locks and sells many times a second (P1-T7), so SPEC 5.1 gives them to the
booking module, which must own its tables. Modules link by id only, with no cross-module FK
(SPEC 0.6), so they can be split into services with their own databases later (Phase 3).
The guarantee comes from **one transaction**: `ShowService.schedule` is `@Transactional`; it saves
the show and prices, then calls booking's public `SeatInventory`, whose method is
`Propagation.MANDATORY`, so it joins that same transaction (and refuses to run without one). Any
exception rolls back everything. Proven from both sides: `SeatInventoryIntegrationTest` (caller
fails after seats → 0 seats; no transaction → `IllegalTransactionStateException`) and
`ShowCreationRollbackIntegrationTest` (seats fail → no show, no prices).

**5. Ownership.**
Bob gets **404 NOT_FOUND**, the same body as for an event id that does not exist. A 403 would
confirm "this event exists, you just can't touch it", which leaks information and helps an attacker
enumerate ids (IDOR, ADR-008). Order of decisions: `@PreAuthorize("hasAnyRole('ORGANIZER',
'ADMIN')")` on `ShowController` passes (he is an organizer; a plain USER would get 403 there,
because the role check reveals nothing about the event); Bean Validation of the body passes; then
`ShowService.schedule` does `events.findById(id).filter(e -> caller.admin() ||
e.isOwnedBy(caller.userId())).orElseThrow(EventNotFoundException::new)`: the filter empties the
Optional, so he gets the same exception as for a missing id. Bob's id comes from his signed JWT
`sub` (`Callers.of`), never from the body. Nothing is written.

**6. Modelling.**
Sections are a true part of the venue: few per venue, created and changed only with the venue,
meaningless alone. So they are one aggregate: `@OneToMany(mappedBy, cascade ALL, orphanRemoval)`,
helper methods set both sides, and loading the venue with its sections is cheap.
Shows are not part of the event in that sense: an event can have hundreds of shows (a tour), each
changes on its own (times, status, later its own version), and they are created one at a time.
A `List<Show>` in `Event` would load every show to add one and make one huge aggregate that every
edit locks. So `Show` is its own aggregate and refers to the event **by id** (`eventId`, with a real
FK in the database because both tables are in catalog). Rule of thumb: own children through a
collection only when they are few, have no life of their own, and always change with the parent;
otherwise reference by id.
