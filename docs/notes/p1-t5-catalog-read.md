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
