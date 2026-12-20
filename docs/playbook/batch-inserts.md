# Batch Inserts

## 1. What and Why

- **What:** sending many INSERTs to the database in one JDBC round trip instead of one trip per
  row. In Hibernate: `hibernate.jdbc.batch_size` (how many statements per batch) and
  `hibernate.order_inserts` (group the same table's inserts together so batches are not broken up).
- **Why it exists here:** creating a show generates every seat (SPEC P1-T4). A 5,000-seat hall =
  5,000 INSERTs. At ~1 ms per round trip that is ~5 s one by one, versus ~100 batches of 50.
  Accept criterion: a 5,000-seat show is created in **well under a second**.
- **The id rule:** batching only works when Hibernate knows each row's id **before** the INSERT.
  - `GenerationType.IDENTITY`: the database makes the id, so `persist()` must run the INSERT
    immediately to learn it → no batching.
  - Our ids: UUIDs set in Java (`Entity.create(...)`) → known up front → batching works.
  - `SEQUENCE` with a pooled allocation also batches (reserves e.g. 50 ids per call).
- **Production failure it prevents:** "create show" on a stadium takes tens of seconds, hits the
  request timeout, and the organizer retries, doubling the load.

## 2. Minimal How

(written in part 4c)

## 3. How It Breaks

## 4. How To Handle

## 5. How To Check

### 5a. Evidence

### 5b. Break-it drills

1. **10,000 seats, default settings vs batching** (part 4d): record both times.

## 6. Trade-offs

## 7. Interview Line
