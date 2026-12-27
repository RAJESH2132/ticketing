# P1-T5 Catalog read side: questions and answers

Every question the learner asks or answers during P1-T5, with the answer. Plan and status: `docs/progress.md`.

## Q1. Step 1 EXPLAIN (2026-12-26)

**What P1-T5 builds:** the public, read-only side of the catalog: `GET /events` (filters `q`,
`city`, `category`, `from`, `to`; cursor pagination, max 50 per page) and `GET /events/{id}` (with
ETag), plus a seed of ~2,000 events and 5,000 shows to measure against. Accept rule: **a list
request runs a small, constant number of SQL queries, whatever the page size (asserted in tests).**

### 1.1 Lazy vs eager
| | Lazy | Eager |
|---|---|---|
| When is the related data loaded? | only when the code first touches it | always, together with the parent |
| Risk | N+1 queries; `LazyInitializationException` after the transaction | loads data nobody asked for, on every query |
| Our rule (SPEC 7.8) | **all associations LAZY**; each use case loads exactly what it needs | never |

Example we already have: `Venue.sections` is LAZY. `venue.getSections()` inside a transaction
runs `SELECT … FROM venue_sections WHERE venue_id = ?` at that moment.

### 1.2 `LazyInitializationException` and open-session-in-view (OSIV)
A lazy collection can only be loaded while its persistence context (the transaction) is open.
Touch it after the service method returned → `LazyInitializationException: could not initialize
proxy - no Session`.
OSIV "fixes" this by keeping the database session open until the HTTP response is written, so the
controller and the JSON writer can trigger queries. We set `open-in-view: false` because:
hidden queries in the view layer (N+1 nobody sees), a database connection held for the whole
request (slow clients exhaust the pool). Instead the service builds the response DTO inside the
transaction.

### 1.3 N+1
"1 query for the list + 1 query per row for its related data."
```
SELECT * FROM venues LIMIT 20;                         -- 1
SELECT * FROM venue_sections WHERE venue_id = ?;       -- +1 for venue 1
SELECT * FROM venue_sections WHERE venue_id = ?;       -- +1 for venue 2  ... 20 times
```
21 queries for 20 rows, 51 for 50: it grows with the page size. Works fine on a laptop with 3 rows,
collapses in production. Analogy: a waiter who goes to the kitchen once per guest instead of
taking the whole table's order at once.

### 1.4 Four fixes
| Fix | How | Good for | Watch out |
|---|---|---|---|
| Fetch join | `select distinct v from Venue v left join fetch v.sections` (our `findAllWithSections`) | load parent + children as entities in 1 query | with pagination of a collection fetch, Hibernate paginates **in memory** (warning HHH90003004) |
| `@EntityGraph` | annotation on a repository method naming the associations to load | same as fetch join, declarative | same pagination problem |
| Batch fetching | `hibernate.default_batch_fetch_size: 50` → lazy loads for 50 parents in one `WHERE venue_id IN (…)` | safety net everywhere | still 1 + N/50 queries, not constant |
| **DTO projection** | a query that selects only the needed columns straight into a record (JPQL `select new …` or native SQL) | **read-only lists** (our choice for `GET /events`) | no entities: cannot be changed and saved |

### 1.5 Keyset (cursor) pagination vs offset
- **Offset:** `ORDER BY starts_at, id LIMIT 20 OFFSET 40`. The database still reads and throws away
  40 rows (slow deep pages), and if a row is inserted or deleted while the user pages, rows shift:
  duplicates or skipped items.
- **Keyset:** remember the last row of the page (sort key + id) and ask for "rows after it":
  `WHERE (starts_at, id) > (:lastStartsAt, :lastId) ORDER BY starts_at, id LIMIT 21`.
  An index on `(starts_at, id)` jumps straight there; inserts elsewhere don't shift the page.
  Fetch **limit + 1** rows: if the extra row exists, there is a next page.
- The cursor sent to the client is **opaque**: base64 of `{sortKey, id}`; clients must not build it.
  Response `{items, nextCursor}` (`nextCursor: null` = last page), like `GET /venues` (ADR-010).
- Cost: no "jump to page 7", only next.

### 1.6 Postgres full-text search
- `tsvector`: a document turned into normalized words (lexemes):
  `to_tsvector('english', 'Coldplay Live in Mumbai')` → `'coldplay':1 'live':2 'mumbai':4`
  ("in" is a stop word and dropped; "running" would become "run").
- `search_vector` column = **generated** from title (weight A) + description (weight B), kept up to
  date by Postgres itself.
- Query: `search_vector @@ websearch_to_tsquery('english', :q)` (accepts Google-like input:
  `coldplay -tribute "live in"`); rank with `ts_rank`.
- **GIN index** on `search_vector`: an inverted index (word → rows), like the index at the back of a
  book. Without it, every search reads every event.
- Why not `title ILIKE '%cold%'`: no stemming, no ranking, and a leading `%` cannot use a normal
  index.

### 1.7 Check questions
1. A page of 20 events also shows each event's next show city, loaded with plain lazy loading. How
   many queries does that take, and why is it called "N+1"?
2. A user is on page 2 of the event list when 3 new events are inserted at the top. What goes wrong
   with offset pagination, and why does keyset pagination not have that problem?

### 1.8 Check answers (2026-12-26)
| # | Learner | Grade | Interview add-on |
|---|---|---|---|
| 1 | 21 queries: 1 for the events + 20 for each event's next show city | correct | "N+1" = **1** query for the list + **N** for the rows. Look closer: the city is on the **venue**, not the show, so per event it is 1 for the show + 1 for its venue → **1 + 2N = 41**. Each extra level multiplies; that is why the list query must fetch everything it shows at once |
| 2 | offset: inserts shift rows → duplicates/skips; keyset: last-seen row as cursor, inserts at the top don't shift | correct | concrete: 3 inserts at the top → page 2 starts 3 rows earlier → the last 3 items of page 1 appear again. Also: offset still reads and discards the skipped rows (deep pages slow); keyset needs a **unique tie-breaker** (`id`) in the sort key, or two rows with the same `starts_at` can be skipped; new top rows are simply not seen until the user starts again (acceptable) |

## Q2. Part 5a decisions and failing tests (2026-12-26)

**Decisions** (learner: "go with recommendations") → **ADR-013**:
PUBLISHED + CANCELLED visible to anyone; DRAFT only to owner/ADMIN, else 404 (same as missing).
Public endpoint, but a sent token is validated (invalid → 401). ETag `"version"`, `If-None-Match`
match → 304. `search_vector` generated by Postgres (title weight A, description B, `english`),
not mapped in `Event`. V10: GIN on `search_vector`, B-tree on `(status, category)`. No
Cache-Control until Phase 2. Same body as the write endpoints.

**Failing tests:**
| File | Tests | Proves |
|---|---|---|
| `catalog/EventReadIntegrationTest` | 14 HTTP/DB | published/cancelled public; draft 404 for anonymous and other organizer; draft visible to owner and admin; draft answers exactly like a missing id; bad UUID 400; invalid token 401 on a public endpoint; 304 on matching `If-None-Match`; 200 + new ETag after a change; search vector finds title words, description words, stems ("running" → "run"), web-search syntax; recomputed on UPDATE; both indexes exist |
| `RoleMatrixIntegrationTest` | +4 | GET_EVENT `{random}` → 404 for anonymous, USER, ORGANIZER, ADMIN |
| `FlywayMigrationIntegrationTest` | changed | migrations 1-10 |

**Why "invalid token → 401" even on a public endpoint:** if we silently treated a bad token as
anonymous, an owner with an expired token would suddenly get 404 for their own draft and think it
was deleted. A 401 tells the client "refresh your token".

**How 304 works:** the client keeps the body and its ETag `"1"`. Next time it sends
`If-None-Match: "1"`. Same version → the server answers 304 with no body (saves the download);
changed → 200 with the new body and ETag `"2"`. (ETag/If-None-Match = "has it changed?" for
reads; ETag/If-Match = "nobody changed it meanwhile?" for writes, 4b.)

## Q3. Build of 5a in detail: V10, public detail, ETag/304 (2026-12-26)

### 3.1 Files
| File | What | Why |
|---|---|---|
| `V10__event_search.sql` | `search_vector` generated column + GIN index + `(status, category)` index | Postgres keeps the vector in sync on every INSERT/UPDATE; GIN = inverted index for `@@` |
| `SecurityConfig` | `GET /api/v1/events/*` → `permitAll` | public detail; `*` = exactly one path segment, so `/events/{id}/shows` stays protected |
| `Event.isPubliclyVisible()` | `status != DRAFT` | the visibility rule lives with the entity |
| `Callers.ofNullable(...)` | `Caller` or `null` for anonymous | the controller of a public endpoint may have no token |
| `EventQueryService.get` | `@Transactional(readOnly = true)`; `findById` + visibility filter → `EventView` or 404 | read use case; readOnly skips dirty checking and lets the driver/DB optimise |
| `EventReadController` | `GET /api/v1/events/{id}`; `checkNotModified(etag)` → 304 | its own class: `EventController` has a class-level `@PreAuthorize` |

### 3.2 The flow of one request
```
GET /api/v1/events/42  (If-None-Match: "1", maybe Authorization: Bearer …)
1. security: path is permitAll; a token, if sent, is still checked → invalid = 401
2. Authentication = JwtAuthenticationToken (logged in) or null (anonymous)
3. EventQueryService.get(42, caller or null)
     findById → not found → 404
     DRAFT and (anonymous, or not owner and not admin) → 404 (same as missing)
     → EventView (version 1)
4. etag = "\"1\""; request.checkNotModified(etag)?
     client sent If-None-Match "1" → 304, ETag "1", no body
     otherwise → 200, ETag "1", JSON body
```

### 3.3 Why `to_tsvector('english', …)` is allowed in a generated column
A generated column may only use IMMUTABLE functions (same input → same output, forever). The
two-argument `to_tsvector(regconfig, text)` with a fixed config is immutable; the one-argument form
depends on the server setting `default_text_search_config`, so Postgres would refuse it.

### 3.4 Check questions
1. Why does the 304 response still carry the ETag header?
2. Why `/api/v1/events/*` and not `/api/v1/events/**` in `SecurityConfig`?

## Q4. "I don't know most of the parts": the 5a code explained line by line (2026-12-26)

**Question:** "Did you write notes for this code, because I don't know most of the parts?"
(Q3 was the short version; this is the slow one.)

### 4.1 The big picture first
We are adding ONE new feature: "anyone can read an event's details". Four pieces:

```
Browser / app
   │  GET /api/v1/events/42
   ▼
SecurityConfig ── "is this URL allowed without login?"  → yes (new line)
   ▼
EventReadController ── "turn HTTP into a Java call, and the answer back into HTTP (+ ETag / 304)"
   ▼
EventQueryService ── "load the event, decide if this caller may see it"
   ▼
Event.isPubliclyVisible() ── "the rule itself: everything except DRAFT"
   ▼
Postgres: events table (now with search_vector, from V10)
```
V10 is separate: it prepares the database for **search** (used in part 5b). Today it only adds a
column and two indexes.

---

### 4.2 V10__event_search.sql, line by line

```sql
ALTER TABLE events
    ADD COLUMN search_vector tsvector
```
- `ALTER TABLE events ADD COLUMN …` = add a new column to an existing table (old rows get it too).
- `search_vector` = the column's name. `tsvector` = its type: a Postgres type that stores
  "the searchable words of a text".

What a tsvector looks like:
```
title = 'Coldplay Live', description = 'An evening of running'
search_vector = 'coldplay':1A 'live':2A 'even':4B 'run':6B
```
- words are lower-cased and cut to their root ("running" → "run", "evening" → "even");
- small words ("an", "of") are dropped (stop words);
- the numbers are positions; A/B are weights (see below).

```sql
    GENERATED ALWAYS AS ( … ) STORED;
```
- **GENERATED ALWAYS AS (formula)** = nobody writes this column; Postgres **computes** it from the
  formula, from other columns of the same row.
- **STORED** = the result is saved on disk (computed when the row is inserted or updated), not
  recomputed on every read.
- Effect: when `EventService.update` changes the title, Postgres updates `search_vector` in the
  same UPDATE. No trigger, no Java code, can never be out of date.
- Like a spreadsheet cell with a formula `=A1&B1`: you never type in it; it follows A1 and B1.

```sql
        setweight(to_tsvector('english', title), 'A') ||
        setweight(to_tsvector('english', description), 'B')
```
| Piece | Meaning |
|---|---|
| `to_tsvector('english', title)` | turn the title into searchable words, using English rules (stems, stop words) |
| `setweight(…, 'A')` | mark these words as "weight A" (most important). Weights are A > B > C > D |
| `||` | in Postgres, "join": glue the two tsvectors into one |
| same for description with `'B'` | description words count, but less |
Why weights: later (5b) we sort results with `ts_rank`; an event with "coldplay" in the **title**
should rank above one that only mentions it in the description.

Why `'english'` must be written out: a generated column may only use functions that always give
the same output for the same input. With the language written in, `to_tsvector` is such a function;
without it, it would depend on a server setting, and Postgres refuses.

```sql
CREATE INDEX ix_events_search_vector ON events USING gin (search_vector);
```
- `CREATE INDEX name ON table (column)` = build an index (a lookup structure) so queries don't
  read the whole table.
- `USING gin` = the index type. The normal type (B-tree) is a sorted list, good for `=`, `<`, `>`.
  **GIN** ("generalized inverted index") is like the index at the back of a book:
  ```
  coldplay → events 7, 42, 311
  run      → events 42, 900
  ```
  Search "coldplay" → jump straight to 7, 42, 311. Without it, Postgres reads every event.
- `ix_events_search_vector` = just a name (our convention: `ix_<table>_<columns>`).

```sql
CREATE INDEX ix_events_status_category ON events (status, category);
```
- A normal B-tree index on two columns, in that order. The public list (5b) always asks for
  `status = 'PUBLISHED'` and often `category = 'MUSIC'`: this index answers both.
- Column order matters: it also helps queries on `status` alone, **not** on `category` alone (like
  a phone book sorted by surname, then first name: easy to find all "Sharma", useless for all
  "Rahul").
- Indexes cost: every INSERT/UPDATE of an event must update them too. We measure the benefit with
  `EXPLAIN` in 5c.

---

### 4.3 SecurityConfig: one new rule
```java
.requestMatchers(HttpMethod.GET, "/api/v1/events/*") // public event detail (ADR-013)
.permitAll()
```
- Spring Security checks every request against these rules **top to bottom**; the first match wins.
- `requestMatchers(HttpMethod.GET, "/api/v1/events/*")` = "a **GET** to `/api/v1/events/<one thing>`".
- `.permitAll()` = allowed without login.
- `*` = exactly **one** path segment: matches `/api/v1/events/42`, not `/api/v1/events/42/shows`
  (that would need `**`). So creating shows still needs a login.
- Only GET: a PUT to the same URL still falls to `anyRequest().authenticated()`.
- "Public" does not mean "token ignored": if a token IS sent, Spring still checks it, and a bad
  one gives 401 (ADR-013).

---

### 4.4 `Event.isPubliclyVisible()`
```java
public boolean isPubliclyVisible() {
  return status != EventStatus.DRAFT;
}
```
- Returns true for PUBLISHED and CANCELLED, false for DRAFT.
- In the entity (not the service) because it is a rule about the event itself, like `isOwnedBy`;
  any future screen asks the same method.

---

### 4.5 `Callers.ofNullable(...)`
```java
static Caller ofNullable(Authentication authentication) {
  return authentication == null ? null : of(authentication);
}
```
- `Authentication` = Spring's object for "who is logged in for this request".
- On a public endpoint with **no** token, Spring passes `null`.
- `condition ? a : b` = Java's short if/else: if null → return null; else → build the normal
  `Caller` (user id + admin flag) with the existing `of(...)`.
- `of(...)` alone would crash on null, which is why this small wrapper exists.

---

### 4.6 `EventQueryService.get(...)`
```java
@Service
public class EventQueryService {
```
- `@Service` = Spring creates one object of this class and injects it where needed (the controller).
- A **separate** class from `EventService`: reads and writes split (a light form of CQRS). Reads
  get their own rules (visibility, later projections) without touching write code.

```java
@Transactional(readOnly = true)
public EventView get(UUID id, Caller caller) {
```
- `readOnly = true`: this transaction will not change data. Hibernate skips dirty checking at the
  end (nothing to compare), and the database can optimise. If code accidentally changed an
  entity here, it would not be saved.
- `caller` may be `null` (anonymous).

```java
return events
    .findById(id)                       // Optional<Event>: a box with the event, or empty
    .filter(event -> …)                 // keep it only if the rule says true; else the box is empty
    .map(EventView::from)               // turn Event into EventView (still inside the box)
    .orElseThrow(EventNotFoundException::new);  // empty box → throw 404; else take the view out
```
`Optional` = a box that holds one value or nothing; it forces us to say what happens when it's
empty. The chain reads top to bottom like sentences.

The rule inside `filter`:
```java
event.isPubliclyVisible()                                   // PUBLISHED or CANCELLED → yes
    || (caller != null                                      // otherwise only for a logged-in caller
        && (caller.admin() || event.isOwnedBy(caller.userId())))  // who is admin or the owner
```
| Event | Caller | Result |
|---|---|---|
| PUBLISHED | anyone, even null | visible |
| DRAFT | null (anonymous) | `caller != null` is false → hidden → 404 |
| DRAFT | other organizer | not admin, not owner → hidden → 404 |
| DRAFT | owner | visible |
| DRAFT | admin | visible |
`caller != null` comes **first** on purpose: Java stops at the first false in `&&`, so
`caller.admin()` is never called on null (that would be a NullPointerException).

Missing event and hidden draft both end as an empty Optional → the same `EventNotFoundException`
→ the same 404 body. That is the "no enumeration" rule.

---

### 4.7 `EventReadController.get(...)`
```java
@RestController
@RequestMapping("/api/v1/events")
class EventReadController {
```
- `@RestController` = this class answers HTTP requests and returns JSON.
- `@RequestMapping("/api/v1/events")` = every method here starts with this path.
- Why not inside `EventController`: that class has `@PreAuthorize("hasAnyRole('ORGANIZER',
  'ADMIN')")` on the **class**, which applies to every method in it, so anonymous readers would
  get 401/403.

```java
@GetMapping("/{id}")
ResponseEntity<EventView> get(
    @PathVariable UUID id, Authentication authentication, WebRequest request) {
```
- `@GetMapping("/{id}")` = handles `GET /api/v1/events/{id}`.
- `@PathVariable UUID id` = take `{id}` from the URL and convert it to a UUID ("abc" → 400, our
  handler).
- `Authentication authentication` = Spring fills it in: the logged-in user, or null.
- `WebRequest request` = Spring's view of the incoming request; we need it for its headers
  (`If-None-Match`).
- `ResponseEntity<EventView>` = we control status + headers + body ourselves.

```java
EventView view = eventQueryService.get(id, Callers.ofNullable(authentication));
String etag = "\"" + view.version() + "\"";
```
- Ask the service (404 thrown from there if hidden or missing).
- Build the ETag: version 1 → the text `"1"` **with** the quote marks (HTTP requires quotes;
  `\"` is how Java writes a quote inside a string).

```java
if (request.checkNotModified(etag)) {
  return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).build();
}
return ResponseEntity.ok().eTag(etag).body(view);
```
- `checkNotModified(etag)` (built into Spring) = "did the client send `If-None-Match` with this
  same ETag?" → true / false. It also handles details like several ETags in one header or `*`.
- true → **304 Not Modified**, the ETag header, **no body** (`.build()` = no body). The client
  shows the copy it already has.
- false → **200**, ETag header, the JSON body.

Timeline of a browser using it:
```
1st visit:  GET /events/42                      → 200, ETag "1", body (2 KB)
2nd visit:  GET /events/42  If-None-Match: "1"  → 304, no body (0 KB): nothing changed
organizer edits → version 2
3rd visit:  GET /events/42  If-None-Match: "1"  → 200, ETag "2", new body
```
Note: the server still loads the event from the database to know its version; 304 saves the
**network** and the client's work, not the query. (Saving the query too is caching: Phase 2.)

---

### 4.8 Check questions (answer in your own words)
1. Who writes `search_vector`, and when does it change?
2. Why does a GIN index help `search_vector @@ …` when a normal index would not?
3. An anonymous user asks for a DRAFT. Walk through `filter(...)`: which part decides, and why can't
   it throw a NullPointerException?
4. What is the difference between `If-None-Match` (here) and `If-Match` (4b)?

## Q5. The full verify failed on a timing test: flaky tests and ADR-014 (2026-12-26)

**What happened:** learner's full `./mvnw verify` after 5a: 323 run, 1 failure,
`ShowIntegrationTest` "5,000-seat show took 1049 ms" (limit 1,000). Not caused by 5a (V10 only
touches `events`); it passed in earlier runs and in PR #8's CI.

**Why:** a wall-clock assertion measures the **machine**, not the code. During a full suite the
laptop runs several Spring contexts, Docker and the IDE at once. Such a test is **flaky**: it
passes or fails without any code change. Flaky tests are dangerous because people learn to ignore
red builds.

**Decision (learner: "assert batching, not time") → ADR-014:**
- The build asserts the **cause** of the speed: the HTTP request prepares **< 50** JDBC statements
  (Hibernate `Statistics`), and the exact seat counts. Batched: the seat INSERT is prepared once
  and reused; unbatched: > 5,000.
- The **time** stays in the drill (`SeatBatchingDrillTest`, `-Ddrill=true`) and in the card/README,
  with the hardware.
- Proven both ways (Claude): `-Dspring.jpa.properties.hibernate.jdbc.batch_size=0` → the test fails
  on the count; normal settings → `ShowIntegrationTest` 24/24.

**Rule to remember (also for 5b):** in CI, assert things that are **deterministic** (query
counts, statement counts, row counts); measure **time** separately and record it with the machine.

**Interview line:** "We had a test asserting a 5,000-row insert under a second; it flaked under
load. I changed it to assert the mechanism, the number of prepared statements, which fails
deterministically if batching is lost, and kept timing in a separate benchmark."

## Q6. Part 5b, step 1: the N+1 break-it drill (2026-12-26)

**File:** `catalog/internal/infra/VenueNPlusOneDrillTest` (skipped unless `-Ddrill=true`).
Uses our one real lazy association, `Venue.sections`, with N = 5, 20, 50 venues (2 sections each).

| Way | What the code does | SQL it should cause |
|---|---|---|
| naive | `venues.findAllById(ids)`, then `venue.getSections().size()` per venue | 1 + N |
| fetch join | `select distinct v from Venue v left join fetch v.sections where v.id in :ids` | 1 |
| batch fetching (2nd run, `default_batch_fetch_size=50`) | same naive code; Hibernate loads sections of up to 50 venues per `IN (…)` | 1 + ⌈N/50⌉ |

Second test: load a venue in a transaction, touch `getSections()` **after** it →
`LazyInitializationException` (open-in-view is off).

Counting: Hibernate `Statistics.getPrepareStatementCount()` (same as the batching drill).

**Prediction asked first** (learner): naive / fetch join for N = 5, 20, 50; what changes with
batch fetching.

Learner prediction (2026-12-26, before running): naive **6, 21, 51**; fetch join **1** each.
Batch-fetching prediction: not given.

### Results
Run 1 (learner, 2026-12-26, defaults):
```
DRILL N+1 default_batch_fetch_size=(none)
DRILL N=5 naive=6 fetchJoin=1
DRILL N=20 naive=21 fetchJoin=1
DRILL N=50 naive=51 fetchJoin=1
DRILL LazyInitializationException: Cannot lazily initialize collection of role
  'com.ticketing.catalog.internal.domain.Venue.sections' with key '34494a4c-…' (no session)
```
Exactly as predicted: naive = 1 + N, fetch join = 1 for every N.

Run 2 (learner, 2026-12-26, `default_batch_fetch_size=50`; no prediction given):
```
DRILL N+1 default_batch_fetch_size=50
DRILL N=5 naive=2 fetchJoin=1
DRILL N=20 naive=2 fetchJoin=1
DRILL N=50 naive=2 fetchJoin=1
```
**Same naive code, 2 queries instead of 51.** When the first venue's sections are touched,
Hibernate sees up to 50 other venues in the persistence context whose sections are not loaded yet
and loads them all at once: `SELECT … FROM venue_sections WHERE venue_id IN (?, ?, … up to 50)`.
Formula: 1 + ⌈N / 50⌉ → N = 50 gives 2, N = 51 would give 3, N = 500 gives 11. So it is a
**safety net** (a forgotten N+1 becomes N/50 + 1), not a fix: it still grows, and still loads whole
entities.

| Fix | N = 5 | N = 20 | N = 50 | Grows with N? |
|---|---|---|---|---|
| none (lazy, naive) | 6 | 21 | 51 | yes, 1 + N |
| batch fetching 50 | 2 | 2 | 2 | slowly, 1 + ⌈N/50⌉ |
| fetch join | 1 | 1 | 1 | no |
| DTO projection (5b build) | 1 | 1 | 1 | no, and only the needed columns |

SPEC 7.8 says "Set `default_batch_fetch_size`": it goes into application.yml in the 5b build as the
safety net; list endpoints still use one query (fetch join or projection).

**Interview line:** "I reproduced N+1 on purpose: 51 queries for 50 venues with lazy loading.
Batch fetching cut it to 2 but still grows with the data; a fetch join or a DTO projection makes it
one query regardless of page size, and a test asserts that count."

## Q7. Part 5b, step 2: GET /events decisions and failing tests (2026-12-26)

**Decisions** (learner: "go with recommendations") → **ADR-015**: list PUBLISHED events with an
upcoming SCHEDULED/ON_SALE show; item = id, title, category, `nextShow {showId, startsAt, venueName,
city, timezone}` (soonest matching show); filters `q` (full text), `category`, and `city`/`from`/`to`
on shows; `sort=date` (default) or `relevance` (only with `q`); opaque base64 cursor tagged with the
sort; `limit` 1-50 (default 20); ONE native SQL query through Hibernate returning a projection;
`GET /api/v1/events` permitAll (bad token still 401); `default_batch_fetch_size: 50` as safety net.

**Failing tests: `catalog/EventListIntegrationTest` (26) + matrix LIST_EVENTS (+4)**
| Group | Tests | Proves |
|---|---|---|
| what is listed | 4 | soonest show first, all item fields, `nextCursor` null on the last page; drafts, cancelled events, past-only, cancelled-show-only and show-less events never listed; an event with 3 shows appears once with its soonest upcoming show; empty page |
| filters | 5 | `city` picks the show in that city as `nextShow`; `from`/`to` range; `category`; `q` alone and with `category`; `sort=relevance` puts title matches (weight A) above description matches (B) |
| pagination | 3 | walking `nextCursor` gives every event once, in order (pages 2+2+1); **an event inserted at the top between pages does not shift page 2** (keyset); default limit 20 + cursor |
| bad input → 400 | 10 | `limit` 0, 51, -1, abc; broken cursors (not base64, "hello", "{}"); a date cursor used with relevance; unknown `sort`; `relevance` without `q` |
| security | 1 | bad token → 401 on the public list |
| acceptance | 3 | **exactly 1 SQL statement** per page for limit 5, 20, 50 (51 events with 2 shows each) |

**How the test data is made:** straight SQL inserts (fast; can create past shows, which the API
refuses). Each test creates its **own random city** and always filters by it, so the shared test
database's other events never appear: isolation without cleaning tables.

## Q8. Part 5b build: GET /events explained file by file, line by line (2026-12-26)

Learner asked for "full code". Claude first ran the code against the tests (26/26 list, 14/14
detail, 56/56 matrix; full verify 355 tests, 0 failures, Checkstyle 0), then removed it so the
learner types it. Reference copy: scratchpad `p1t5-5b-solution` (temporary).

### 8.1 The big picture: who calls whom

```
GET /api/v1/events?city=Pune&q=jazz&limit=20
  │
  ├─ SecurityConfig ......... GET /api/v1/events is permitAll (bad token still → 401)
  ├─ EventReadController.list  turns ?city=…&limit=… into Java values (wrong type → 400)
  │     └─ new EventListParams(...)          raw values, null = not given
  ├─ EventQueryService.list   CHECKS everything, decides defaults, decodes the cursor
  │     └─ new EventListCriteria(...)        clean values, ready for SQL
  ├─ EventListRepository.find  builds ONE SQL text, binds values, runs it   ← the only DB trip
  │     └─ List<EventListRow>                one row per event (flat DTO, no entities)
  └─ back in the service: keep `limit` rows, make nextCursor from the last one
        └─ EventListPage {items: [EventListItem…], nextCursor}  → JSON
```

Analogy: the controller is the **reception desk** (reads the form), the service is the **checker**
(rejects bad forms, fills blanks with defaults), the repository is the **archive clerk** (one trip
to the shelves with an exact list).

| File | Layer | Job in one line |
| --- | --- | --- |
| `EventSort` | application | the two orders, DATE and RELEVANCE; parses `sort=` |
| `EventListRequestInvalidException` | application | 400 `VALIDATION_FAILED` for limit, sort, cursor |
| `EventCursor` | application | turn "where I stopped" into opaque text and back |
| `EventListParams` | application | the raw query parameters |
| `EventListItem` (+ `NextShow`) | application | one card of the JSON response |
| `EventListPage` | application | `{items, nextCursor}` |
| `EventListCriteria` | infra | the checked search the SQL needs |
| `EventListRow` | infra | one result row of the SQL |
| `EventListRepository` | infra | builds and runs the one SQL statement |
| `EventQueryService.list` | application | the rules: limit, sort, cursor, defaults, next page |
| `EventReadController.list` | api | `@GetMapping` with 8 optional `@RequestParam`s |
| `SecurityConfig` | config | add `"/api/v1/events"` to the public GET list |
| `application.yml` | config | `default_batch_fetch_size: 50` (safety net, SPEC 7.8) |

Why are `EventListCriteria`/`EventListRow` in **infra** and not application? Because application
already depends on infra (services use repositories). If infra used application types, the two
packages would depend on each other: a cycle. So infra owns the types its own query needs.

### 8.2 `EventSort`

```java
public enum EventSort { DATE, RELEVANCE;
  static EventSort parse(String value) {
    if (value == null || value.isBlank()) return DATE;            // not given → default
    return switch (value.toLowerCase(Locale.ROOT)) {              // "Date", "DATE" also OK
      case "date" -> DATE;
      case "relevance" -> RELEVANCE;
      default -> throw new EventListRequestInvalidException(...); // sort=price → 400
    };
  }
}
```

- `Locale.ROOT`: lower-casing without the computer's language rules (in Turkish, "I" lower-cases
  to a dotless ı, and "PRICE".toLowerCase() would break). Always use ROOT for codes.
- Why not `@RequestParam EventSort sort` and let Spring convert? Spring would need "DATE" in
  capitals, and the error text would be generic. Parsing ourselves gives lower-case values in the
  URL (`sort=date`, as SPEC 6 writes it) and a clear message.

### 8.3 `EventListRequestInvalidException`

Same pattern as `ShowRequestInvalidException`: extends `ApiException` with 400 and
`VALIDATION_FAILED`. `GlobalExceptionHandler.handleApiException` turns it into the standard error
JSON. No new handler code needed: that's the payoff of the one-exception-base design.

### 8.4 `EventCursor`: the most interview-relevant small file

```java
record EventCursor(EventSort sort, Instant startsAt, Float rank, UUID id)
```

What a cursor must remember: **the sort key of the last item sent, plus its id.**
- sort DATE → the last item's `startsAt` + `id`
- sort RELEVANCE → the last item's `rank` + `id`
- `Float` (capital F, an object) so it can be `null` when the sort is DATE.

`afterDate(...)` / `afterRank(...)`: two small "named constructors", so callers can't mix up
which field to fill.

**encode()**, line by line:
1. `key` = the instant as text (`2027-01-02T10:00:00Z`) or the rank as text (`0.0607927`).
2. `text` = `"DATE|2027-01-02T10:00:00Z|3f2a…"`: three parts joined by `|`.
3. Base64**url** without padding → `REFURXwyMDI3LTAx…`. "url" variant uses `-` and `_` instead
   of `+` and `/`, so the cursor can sit in a URL safely. No `=` padding: shorter, nothing to escape.

Why base64 if it's not secret? It's **opaque**: a signal to clients "don't parse me, just send me
back". We can change what's inside later without breaking anyone. (It is not security: anyone can
decode it. That's fine because we validate everything we decode.)

**decode(cursor, expectedSort)**, line by line:
1. Base64url-decode. Not base64 (`not-base64!!`) → `IllegalArgumentException`.
2. Split on `|` (the `\\|` is because `split` takes a regex, where `|` means "or"; `-1` keeps empty
   parts so `"DATE||"` is seen as 3 parts with empty values and fails later, not silently).
3. Not exactly 3 parts → `"hello"` (`aGVsbG8=`) and `"{}"` (`e30=`) fail here.
4. `EventSort.valueOf(parts[0])` → unknown name throws `IllegalArgumentException`.
5. Sort mismatch → a DATE cursor sent with `sort=relevance` fails (test "made for another sort").
   Without this check the SQL would get a null rank and either crash (500) or give nonsense.
6. `UUID.fromString` → bad id throws `IllegalArgumentException`.
7. `Instant.parse` → bad date throws `DateTimeParseException` (a `DateTimeException`);
   `Float.parseFloat` → bad number throws `NumberFormatException` (an `IllegalArgumentException`).
8. The `catch` turns **all** of these into our 400. Rule: **client input must never cause a 500**.

### 8.5 `EventListParams`, `EventListItem`, `EventListPage`

- `EventListParams`: 8 fields, all may be null. `Integer limit` (not `int`) so "not given" is
  null, not 0. `EventCategory category` is already an enum: Spring converts `category=COMEDY`;
  `category=FOOD` → `MethodArgumentTypeMismatchException` → 400 by the existing handler.
- `EventListItem(id, title, category, nextShow)` with nested record `NextShow(showId, startsAt,
  venueName, city, timezone)`. Nested so the JSON is `"nextShow": {…}`.
  `from(EventListRow row)` copies the flat row into the nested shape.
- `EventListPage(items, nextCursor)`: Jackson writes `"nextCursor": null` on the last page.

### 8.6 `EventListCriteria` and `EventListRow` (infra)

- Criteria = the **checked** version of the params: blank strings already null, `from` already
  defaulted, cursor already decoded into `afterStartsAt` / `afterRank` / `afterId`,
  `fetchSize = limit + 1`.
- Row = exactly the 9 columns the SQL selects. `float relevance` is primitive here: the SQL always
  returns a number (`0` when there is no `q`).

### 8.7 `EventListRepository`: the SQL, built piece by piece

The finished SQL for `?city=Pune&q=jazz&cursor=…` (sort date) looks like this:

```sql
SELECT e.id AS event_id, e.title, e.category,
       ns.show_id, ns.starts_at, ns.venue_name, ns.city, ns.timezone,
       ts_rank(e.search_vector, websearch_to_tsquery('english', :q)) AS relevance
FROM events e
CROSS JOIN LATERAL (                                   -- (1) per event: its next matching show
    SELECT s.id AS show_id, s.starts_at, v.name AS venue_name, v.city, v.timezone
    FROM shows s JOIN venues v ON v.id = s.venue_id
    WHERE s.event_id = e.id                            -- (2) "e" from OUTSIDE: that's LATERAL
      AND s.status IN ('SCHEDULED', 'ON_SALE')
      AND s.starts_at >= :from                         -- always (default now)
      AND v.city = :city                               -- only if city given
    ORDER BY s.starts_at, s.id LIMIT 1                 -- (3) the soonest one only
) ns
WHERE e.status = 'PUBLISHED'
  AND e.search_vector @@ websearch_to_tsquery('english', :q)   -- only if q given
  AND (ns.starts_at, e.id) > (:afterStartsAt, :afterId)        -- only if cursor given
ORDER BY ns.starts_at, e.id
LIMIT :fetchSize                                       -- limit + 1
```

**(1)+(2) LATERAL** in plain words: a normal subquery in FROM runs once and can't see other tables
of the query. `LATERAL` lets the subquery **see the current outer row** (`e.id`), so Postgres runs
it once per event: "for this event, find its soonest matching show". Think of a `for` loop:
`for each event e: ns = first matching show of e`.

**CROSS JOIN** (not LEFT JOIN): if the subquery finds **no** show (only past, only cancelled, wrong
city, out of range), the event gets **no row at all**, so it drops out of the list. That single
word implements ADR-015 rule 1 ("listed only with an upcoming show") and the city/from/to filters.

**(3) LIMIT 1 inside**: one row per event, so an event with 3 shows appears once (test
"several shows"), and that row *is* the `nextShow`. `s.id` in ORDER BY breaks ties if two shows
start at the same second, so the result never flips between runs.

**Row comparison `(ns.starts_at, e.id) > (:afterStartsAt, :afterId)`**: compares like a dictionary:
first by `starts_at`; only if equal, by `id`. Means "strictly after the last item I sent". This is
**keyset pagination**: the next page is found by *value*, not by "skip N rows". An event inserted
at the top doesn't shift anything (test "inserted between pages").

**Relevance version**: `ORDER BY relevance DESC, e.id`; keyset becomes
`rank < :afterRank OR (rank = :afterRank AND e.id > :afterId)`: written out because the two
directions differ (rank goes **down**, id goes **up**), and the tuple `>` only works when all
parts go the same way. `RANK` is written twice in SQL because a WHERE can't use the SELECT alias
`relevance` (WHERE runs before SELECT); ORDER BY can (it runs after).

**`CAST(0 AS real)`** when there is no `q`: the column `relevance` must still exist with the same
type (`real` = what `ts_rank` returns), so the row mapping is the same in every case.

**Dynamic SQL without SQL injection.** The rule the code follows:
- appended to the SQL text: only **fixed strings written in this file** (`" AND v.city = :city"`);
- user values go **only** into `params` → `query.setParameter(name, value)`; the driver sends
  them separately from the SQL text, so `city = "x' OR '1'='1"` is just a strange city name.
- `params` is a `LinkedHashMap` (keeps insertion order; handy when debugging).
- Why not one fixed SQL with `(:to IS NULL OR s.starts_at < :to)`? It works, but Postgres must
  guess the type of a null parameter (often an error with `timestamptz`), and the planner plans
  for the worst case. Appending only the needed pieces keeps the SQL simple and index-friendly.

**Running it:**
- `entityManager.createNativeQuery(sql, Tuple.class)`: a **native** query (real Postgres SQL;
  JPQL has no `LATERAL`, `@@`, `ts_rank`). `Tuple` = rows whose columns we read **by name**.
- `.unwrap(NativeQuery.class)`: step from the standard JPA interface to Hibernate's own, because
  `addScalar` is Hibernate-only.
- `addScalar("starts_at", StandardBasicTypes.INSTANT)`: "this column, read it as this Java type".
  Without it, Hibernate guesses (a `timestamptz` might arrive as `OffsetDateTime` or `Timestamp`).
- `params.forEach(query::setParameter)`: binds every `:name`.
- `getResultList()` → **one** SQL statement → `toRow` copies each Tuple into an `EventListRow`.
- `@SuppressWarnings("unchecked")`: `unwrap` returns a raw `NativeQuery`; we know it is
  `NativeQuery<Tuple>`, the compiler can't. (First version used `row[3]`; Checkstyle rejected
  `3`…`8` as magic numbers; reading by name fixed it and reads better.)

**Why through Hibernate and not JdbcTemplate?** Both run the same SQL. But Hibernate's
`Statistics` (used by the "exactly 1 statement" test) only counts what goes through Hibernate
(ADR-015 alternatives).

**Why is it ONE query whatever the limit?** No entities are loaded, so there is nothing lazy to
load later: the event, its next show and the venue all come back in the same row (DTO projection).
Compare the N+1 drill (Q6): entities + lazy `getSections()` gave 1 + N.

### 8.8 `EventQueryService.list`, line by line

```java
int limit = checkedLimit(params.limit());          // null → 20; <1 or >50 → 400
String q = blankToNull(params.q());                // "  " counts as "not given"
EventSort sort = EventSort.parse(params.sort());   // unknown → 400
if (sort == RELEVANCE && q == null) throw 400;     // nothing to rank by
EventCursor after = cursor == null ? null : EventCursor.decode(cursor, sort); // bad → 400
Instant from = (from == null || from.isBefore(now)) ? now : from;  // never list past shows
```

Order matters: **all checks first, then the database**. A bad request never costs a query.

`from` clamp: ADR-015 lists only events with an **upcoming** show. A client sending
`from=2020-01-01` would otherwise see past shows; clamping to `now` keeps the rule in one place.

```java
List<EventListRow> rows = eventLists.find(new EventListCriteria(..., limit + 1));
boolean hasMore = rows.size() > limit;                       // got the extra row?
List<EventListRow> page = hasMore ? rows.subList(0, limit) : rows;  // drop the extra row
String nextCursor = hasMore ? cursorAfter(page.getLast(), sort).encode() : null;
```

**The limit + 1 trick:** ask for 21 when the client wants 20. Got 21 → there is a next page (and
we don't show the 21st). Got ≤ 20 → last page, `nextCursor = null`. The alternative, a second
`COUNT(*)` query, costs a full scan and breaks "1 statement per page".

The cursor is built from the **last row shown** (`page.getLast()`, Java 21), never the extra row:
the next page must start right after what the client actually saw.

`@Transactional(readOnly = true)`: tells Spring/Hibernate "no writes": no dirty checking,
the connection is marked read-only. It does not add a query (the count test proves it).

### 8.9 `EventReadController.list`

```java
@GetMapping                                    // GET /api/v1/events (class has the prefix)
EventListPage list(@RequestParam(required = false) String q, ..., Integer limit)
```

- `@RequestParam(required = false)`: `?q=` missing → `null` instead of 400.
- The name comes from the Java parameter name (the build compiles with `-parameters`).
- Type conversion is Spring's: `limit=abc`, `category=FOOD`, `from=yesterday` →
  `MethodArgumentTypeMismatchException` → 400 `VALIDATION_FAILED` (existing handler).
  `from=2027-01-05T10:00:00Z` → `Instant` (Spring knows ISO instants).
- No `Authentication` parameter: drafts are never listed, so who calls doesn't matter.
- Returns the record directly; Spring makes it JSON with status 200.

### 8.10 `SecurityConfig` and `application.yml`

- `.requestMatchers(HttpMethod.GET, "/api/v1/venues", "/api/v1/events")`: the existing
  `"/api/v1/events/*"` rule matches `/events/{id}` only (one segment after it), **not** `/events`
  itself. Without the new entry, anonymous `GET /events` → 401 (matrix row would fail).
- `default_batch_fetch_size: 50`: not used by this query (no entities). It is the **safety net**
  from the drill (Q6 run 2): any future lazy collection load becomes 1 + ⌈N/50⌉ queries instead
  of 1 + N.

### 8.11 Verified results (Claude, before removing the code)

| Run | Result |
| --- | --- |
| EventListIntegrationTest | 26/26 |
| EventReadIntegrationTest | 14/14 (detail still fine) |
| RoleMatrixIntegrationTest | 56/56 (LIST_EVENTS 200 × 4) |
| Full `./mvnw verify` | 355 run, 0 failures, 3 skipped (drills), Checkstyle 0 |

### 8.12 Check questions (answer in your own words)

1. Why `CROSS JOIN LATERAL` and not `LEFT JOIN LATERAL`? What would change in the list?
2. Why do we fetch `limit + 1` rows instead of running `COUNT(*)`?
3. A client sends a DATE cursor with `sort=relevance`. What happens, and why must we check it?
4. Show how `city = "x' OR '1'='1"` is harmless in this code.
5. Why does the relevance keyset use `<`/`=` written out instead of `(rank, id) < (…)`?

### 8.13 Interview lines

- "The public list is one native SQL statement: a `LATERAL` subquery picks each event's next
  matching show, so filtering on shows and building the item happen in the same query. It's a DTO
  projection, so there's no N+1, and a test asserts exactly one statement for 5, 20 and 50 rows."
- "Pagination is keyset: an opaque base64 cursor holds the last sort key and id; the next page is
  `WHERE (starts_at, id) > (…)`. Fetching limit + 1 tells us if there is another page, without a
  count query. Inserts between pages don't cause duplicates or gaps."
- "The SQL is built dynamically, but only from constant fragments; every user value is a bound
  parameter, so it's injection-safe. Every malformed cursor or parameter is a 400, never a 500."
