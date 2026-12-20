# JPA Entity Lifecycle

## 1. What and Why

- **What:** every JPA entity is in one of four states, and Hibernate's behaviour depends on it:

  | State | Means | Example in this project |
  | --- | --- | --- |
  | new (transient) | plain Java object; Hibernate does not know it | `Venue.create(...)` before `save` |
  | managed | in the persistence context (a per-transaction map keyed by id); changes are written automatically at flush/commit (**dirty checking**) | an `Event` loaded in `UpdateEventService`: change the title, no `save` needed |
  | detached | the transaction ended; changes are no longer tracked | an entity kept after the service method returns |
  | removed | delete scheduled; the DELETE runs at flush | `repository.delete(show)` |

- **Cascade:** "do the same to my children". `cascade = PERSIST` on `Venue.sections` saves the
  sections when the venue is saved.
- **Orphan removal:** "a child taken out of the parent's collection is deleted"
  (`venue.removeSection(s)` → DELETE).
- **Bidirectional pitfall:** the **owning side** is the `@ManyToOne` (it holds the foreign key);
  Hibernate ignores the `mappedBy` side when writing. Set only the list side and nothing is
  saved; hence `addSection`/`removeSection` helpers that set both sides.
- **Why it matters here:** the catalog is the first parent-child aggregate in the project
  (venue → sections, event → shows → pricing), and a show creates thousands of seat rows in one
  transaction (ADR-009).
- **Production failures it prevents:**
  - children silently not saved (or saved without their parent link) because only one side was set;
  - children deleted by accident: `cascade = REMOVE` on a link that is not true ownership;
  - a show committed with half its seats because the work was split over several transactions.

## 2. Minimal How

(written in part 4a)

## 3. How It Breaks

(written in parts 4a-4c)

## 4. How To Handle

(written in parts 4a-4c)

## 5. How To Check

### 5a. Evidence

### 5b. Break-it drills

## 6. Trade-offs

## 7. Interview Line
