# Keyset (Cursor) Pagination

## 1. What and Why

- **What:** instead of "skip 40 rows, give me 20" (**offset**), the client sends back a **cursor**
  that says "I stopped after the item with sort key X and id Y", and the next page is
  `WHERE (key, id) > (X, Y) ORDER BY key, id LIMIT 21`.
- **Opaque cursor:** the client gets `nextCursor` as base64url text and sends it back unchanged.
  It doesn't parse it, so the server can change what's inside later. `nextCursor: null` = last page.
- **Why it exists here:** SPEC 7.2: lists that can grow use keyset, response `{items, nextCursor}`,
  default 20, max 50. Used by `GET /events` (ADR-015) and `GET /events/{id}/shows` (ADR-016).
- **Two problems of offset it fixes:**
  - **Wrong results under inserts:** a new item lands on page 1 while the user reads it; with
    `OFFSET 20` page 2 starts one row early, so the user sees an item **twice** (or skips one on
    deletes).
  - **Slow deep pages:** `OFFSET 100000` makes the database read and throw away 100,000 rows.
    Keyset jumps straight to the position through the index: page 5,000 costs the same as page 1.
- **Production failure it prevents:** infinite scroll on a busy list shows duplicate cards, and
  crawlers paging deep into the catalog push database CPU up with ever-growing OFFSET scans.

## 2. Minimal How

1. **A total order:** sort key + a unique tie-breaker: `ORDER BY ns.starts_at, e.id`. Without the
   id, two events at the same time could swap between pages.
2. **Fetch `limit + 1`:** if 21 rows come back for limit 20, there is a next page; show 20, build
   the cursor from the **20th** (the last one shown). No `COUNT(*)` query.
3. **The keyset condition:**
   - one direction (date): `(ns.starts_at, e.id) > (:afterStartsAt, :afterId)` (SQL row
     comparison, native query) or written out in JPQL:
     `s.startsAt > :a OR (s.startsAt = :a AND s.id > :id)`;
   - mixed directions (relevance **desc**, id **asc**): written out,
     `rank < :r OR (rank = :r AND e.id > :id)`.
4. **The cursor codec** (`EventCursor`, `ShowCursor`):

   ```java
   String text = sort.name() + "|" + key + "|" + id;           // "DATE|2027-01-02T10:00:00Z|…"
   return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(UTF_8));
   ```

   Decoding validates everything (base64, 3 parts, sort matches the request, `Instant`/`float`/
   `UUID` parse) and turns **any** problem into 400 `VALIDATION_FAILED`, never 500.
5. **An index matching the order** makes "jump to the position" cheap:
   `ix_shows_event_starts (event_id, starts_at)` for shows of an event.

## 3. How It Breaks

| Failure | What you see |
| --- | --- |
| no tie-breaker in ORDER BY | items with equal keys duplicated or missing across pages, randomly |
| cursor built from the extra (21st) row | one item skipped at every page boundary |
| tampered / truncated cursor not validated | 500 (`IllegalArgumentException`, `DateTimeParseException`), or a crafted value hitting the SQL |
| cursor from one sort used with another | null or wrong key in the SQL → 500 or nonsense results |
| `catch (Exception e)` in decode | real bugs (e.g. a NullPointerException) hidden as 400 "bad cursor" (found in 5c review, notes 10.9) |
| float sort key (relevance) | equality must round-trip exactly; stable only while data doesn't change between pages (ADR-015) |
| sort key not indexed | keyset still correct but each page scans and sorts |

## 4. How To Handle

| Failure | Fix | Proof |
| --- | --- | --- |
| unstable order | always `ORDER BY key, id` | `should_walkAllPagesWithoutGapsOrDuplicates_when_followingNextCursor` (both list tests: 2 + 2 + 1) |
| duplicates under inserts | keyset, not offset | `should_continueWhereItStopped_when_eventsAreInsertedBetweenPages` (and `…showsAreInserted…`) |
| broken cursors | validate in `decode`, catch only the expected exceptions | `should_return400_when_cursorIsBroken` (`not-base64!!`, `aGVsbG8=` = "hello", `e30=` = "{}") |
| cursor for another sort | the sort tag inside the cursor must match | `should_return400_when_cursorWasMadeForAnotherSort` |
| bad limit | 1-50, default 20 | `should_return400_when_limitIsOutOfRange` (0, 51, -1, abc), `should_return20…_when_limitIsNotGiven` |

## 5. How To Check

- Walk the pages with curl: `GET /api/v1/events?limit=2`, then `&cursor=<nextCursor>` until
  `nextCursor` is null.
- Decode a cursor to see inside: PowerShell
  `[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String("<cursor>" + "=="))` (add `=` until
  the length is a multiple of 4; replace `-`/`_` with `+`/`/`).
- `EXPLAIN` the next-page query: it should use an index on the sort key, not Seq Scan + Sort.

### 5a. Evidence (2026-12-26 / 27)

- `EventListIntegrationTest` 26/26 and `EventShowsIntegrationTest` 25/25 green, including the
  insert-between-pages tests (learner's full verify: 384 run, 0 failures).
- Shows of one event with `ix_shows_event_starts`: 13 pages read instead of 89 (EXPLAIN drill #3).

### 5b. Break-it drills

1. **Offset vs keyset under an insert** (the test, 2026-12-26): page 1 (limit 2) = First,
   Second; then a new event appears at the **top**; page 2 with the cursor = Third, Fourth.
   Prediction for offset (`OFFSET 2`): page 2 would be Second, Third: "Second" shown twice.
   Keyset continues strictly after Second's `(starts_at, id)`: no duplicate. Kept as a permanent
   test rather than a one-off drill.

## 6. Trade-offs

| | Offset | Keyset |
| --- | --- | --- |
| jump to page 37 | yes | no (only next; "previous" needs a reversed query) |
| total count / page numbers | easy (`COUNT(*)`, slow on big tables) | not provided |
| stable under inserts/deletes | no | yes |
| deep pages | slower and slower | constant |
| sort options | any column | each sort needs its own key in the cursor (and ideally an index) |
| client effort | page numbers | store and send back an opaque token |

SPEC 7.2: benchmark offset vs keyset on a million rows once (Phase 5).

## 7. Interview Line

**30 seconds:** "My list endpoints use keyset pagination: the client gets an opaque cursor holding
the last item's sort key and id, and the next page is `WHERE (starts_at, id) > (cursor) ORDER BY
starts_at, id LIMIT 21`. Unlike offset, it doesn't repeat or skip items when rows are inserted
between pages, which I test, and page 1,000 costs the same as page 1 because it seeks through the
index instead of reading and discarding rows."

**3 minutes:**
1. **Total order:** sort key plus id as tie-breaker, otherwise equal keys swap between pages.
2. **limit + 1:** tells me if a next page exists without a count query; the cursor comes from the
   last row shown.
3. **Opaque, validated cursor:** base64url of `sort|key|id`; every malformed, tampered or
   other-sort cursor is a 400, never a 500; I catch only the exceptions bad input can cause.
4. **Mixed directions:** relevance descending with id ascending can't use a tuple comparison, so I
   write the OR form.
5. **Trade-off and scale:** no page numbers or "jump to page"; I'd pair it with an index on
   `(filter, sort key, id)` and, for the event list, a stored `next_show_at` column so the page is
   an index range scan.
