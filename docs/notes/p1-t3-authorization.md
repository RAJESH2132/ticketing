# P1-T3 Authorization: questions and answers

Every question the learner asks during P1-T3, with the answer. Plan and status: `docs/progress.md`.

## Q1. Step 1 EXPLAIN (2026-12-13)

**Authentication** = who are you? (P1-T1/T2: login, tokens). **Authorization** = what may you do?
(P1-T3). Two different checks; real apps need both:

| Check | Question | Example | Where |
| --- | --- | --- | --- |
| **RBAC** (role-based) | is your ROLE allowed this kind of action? | only ORGANIZER creates events; only ADMIN locks a user | endpoint/method: `@PreAuthorize("hasRole('ADMIN')")` |
| **Ownership** | is this PARTICULAR thing yours? | cancel a booking, but only YOUR booking | application layer: `findByIdAndOwnerId(id, me)` |

Analogy: a hotel. The role (guest, cleaner, manager) decides which KINDS of doors you may open;
ownership decides WHICH room: a guest key opens a guest room, but only their own.

**IDOR** (Insecure Direct Object Reference): logged in, open `/bookings/123`, change to `/124`,
see a stranger's booking. The role check passed; nobody asked "is 124 yours?". One of the most
common real-world API vulnerabilities.

| Status | Means |
| --- | --- |
| 401 | we don't know who you are (no/bad token) |
| 403 | we know you, but your ROLE may not do this |
| 404 | someone else's resource: pretend it doesn't exist (a 403 would confirm it exists → enumeration) |

Roles: `user_roles` table → JWT `roles` claim at login (today hard-coded `["USER"]`) → Spring
authorities `ROLE_USER`, `ROLE_ADMIN`. Trade-off: a role change takes effect only with the next
access token (≤ 15 minutes): the price of stateless tokens.

Check questions (asked 2026-12-13; learner first asked for study notes, then answered):
1. A USER calls an ADMIN-only endpoint with a valid token: 401 or 403? With no token at all?
   Learner: "403; no token → 401". **Correct.**
2. User A requests user B's booking by id: why 404 and not 403?
   Learner: "403 would tell the other user that data exists for that booking, so we say not
   found if it doesn't belong to them". **Correct.** Interview word to add: *enumeration*
   (trying ids one by one; every 403 would confirm a real record).

Decision: prove IDOR on "my sessions" (`/users/me/sessions/{id}`) in P1-T3; P1-T4 (events)
and P1-T7 (bookings) add their endpoints to the same role matrix and their own IDOR tests.
Accepted 2026-12-13 (learner: "go with what you recommend") → ADR-008.

## Q2. How many things are left in this part and in the tasks? (2026-12-13)

P1-T3 has 4 parts: 3a real roles in the JWT (migration, default USER, TokenService, claim →
authorities); 3b RBAC (`@EnableMethodSecurity`, first ADMIN endpoint, role matrix test, no roles
in request bodies); 3c ownership + IDOR on "my sessions" (list, revoke one, other's id → 404);
3d break-it drills, card sections 2-7, quiz, verify, commit + PR. About 3-4 sessions.
Phase 1 after P1-T3: 9 more tasks (P1-T4 to P1-T12; P1-T11 is "Should", the rest "Must").

## Q3. One person is an organizer for some events and a buyer for others: how? (2026-12-13)

Two different ideas, stored in two different places:

| Idea | Question | Stored in |
| --- | --- | --- |
| **Role** (global) | what KIND of actions may this person ever do? | `user_roles`: one row per role, so a person can have USER **and** ORGANIZER |
| **Relationship** (per resource) | is this person the organizer of THIS event / the buyer of THIS booking? | `events.organizer_id`, `bookings.user_id` (ownership) |

Ana with roles USER + ORGANIZER: creates "Jazz Night" (`events.organizer_id = Ana`) and buys a
ticket for "Rock Fest" (`bookings.user_id = Ana`). Editing Jazz Night: role check (ORGANIZER)
+ ownership check (`organizer_id = Ana`). Editing Rock Fest: role passes, ownership fails → 404.
No per-event roles table is needed; that is what the ownership column already says. A real
per-event role table (e.g. co-organizers, door staff) would be ReBAC / "event_members"; not in
the SPEC, add only if a feature needs it.

## Q4. Should user_roles have created_at? (2026-12-13)

SPEC 5.1: every table has `created_at`. Added to V5: `created_at timestamptz NOT NULL DEFAULT now()`
("when was Ana made ADMIN?" is an audit question). No `updated_at`: role rows are only inserted or
deleted, never updated. The DEFAULT fills old users in the backfill `INSERT ... SELECT`; Java code
granting roles sets it from the injected `Clock` like every other timestamp (SPEC 7.7).

## Q5. Separate UserRole entity (A) vs @ElementCollection inside User (B): the difference (2026-12-13)

| | A: `UserRole` entity + `UserRoleRepository` | B: `@ElementCollection Set<Role> roles` in `User` |
| --- | --- | --- |
| Who owns the rows | the role row is its own small object, saved by its own repository | part of the `User` object; JPA writes `user_roles` when the user is saved |
| Grant a role | `userRoles.save(UserRole.grant(userId, Role.USER, clock))` | `user.getRoles().add(Role.USER)` then save the user |
| Read roles for the token | `userRoles.findRolesByUserId(id)`: one explicit query | `user.getRoles()`: lazy, a hidden query (or LazyInitializationException outside a transaction) |
| `created_at` | a normal field, set from `Clock` | element collections hold only the value: no extra columns, DB default only |
| On change | insert / delete exactly one row | Hibernate may DELETE all roles of the user and re-INSERT them |
| Pattern in this repo | same as `UserIdentity` | new pattern |

Analogy: A = the hotel keeps a separate key-card log (who, which card, when issued);
B = the cards are written on the guest's registration form, and to change one, the form is
rewritten. Choice: see progress (recommended A).

## Q6. What does @Enumerated do? Why a List if a user has one role? (2026-12-13)

**@Enumerated(EnumType.STRING)** tells JPA how to store a Java enum in a column. Default is
ORDINAL = the position number (USER → 0, ORGANIZER → 1, ADMIN → 2). Danger: insert a new value
in the middle of the enum and every stored number now means a different role (a USER could
become an ADMIN). STRING stores the name ('USER'), which survives reordering, is readable in SQL,
and matches the V5 CHECK constraint (`role IN ('USER', 'ORGANIZER', 'ADMIN')`). Same reason
`User.status` uses it.

**List:** a user can have SEVERAL roles at once (Ana: USER + ORGANIZER; an admin: USER + ADMIN);
that is why `user_roles` has one row per (user, role) with the pair as PK (Q3). A role is not
"what you are" but "what kinds of actions you may do", and permissions add up.
`findByIdUserId` returns all rows for that user: often 1, sometimes 2-3.

Review of pieces 2-3: `UserRole.id` → `UserRole.Id` in the repository (type, not field);
`id.role` → `id.role()` (record accessor); 4-space indentation → `spotless:apply`.

## Q7. 3a step 4: two red tests after adding the converter (2026-12-13)

`./mvnw verify` → 115 tests, 2 failures. Real messages:
- `["ROLEUSER", "ROLEORGANIZER", "FACTOR_BEARER"]` expected `["ROLE_USER", "ROLE_ORGANIZER"]`
- no roles claim: expected empty but was `["FACTOR_BEARER"]`

Two causes:
1. **Learner bug:** prefix `"ROLE"` instead of `"ROLE_"` → `ROLEADMIN`; `hasRole('ADMIN')` looks
   for exactly `ROLE_ADMIN`, so every role check would silently deny. The test caught it.
2. **Test bug (Claude's):** Spring Security 7 adds a `FACTOR_BEARER` authority to every bearer-token
   login: a record of HOW the caller authenticated (for multi-factor rules such as "password AND
   one-time code"), not a permission. The tests now ignore `FACTOR_*` authorities.
