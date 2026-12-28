# Review queue

Questions to re-answer from memory later. Remove an item once you answer it well twice.

| Added | Topic | Question | Why it's here |
| --- | --- | --- | --- |
| 2026-11-30 | Maven | Difference between `dependencyManagement` and `dependencies`; why is the parent's `<dependencies>` empty? | Check answer needed a correction (notes Q1, Q11); quiz Q1 answered by Claude |
| 2026-12-01 | Architecture tests | Why an ArchUnit test instead of package-private? Why test the rule with fixtures? | P0-T1 quiz Q2 answered by Claude, not by the learner |
| 2026-12-01 | Version drift | Child POM pins `jackson-databind:2.12.0`. What happens, which gate catches it, what breaks in prod? | P0-T1 quiz Q3 answered by Claude; the answer is subtle (notes Q27) |
| 2026-12-02 | Docker | Container "running" vs "healthy": what is the difference, and who decides "healthy"? | P0-T2 check question 2 was mixed up (notes p0-t2 Q2) |
| 2026-12-02 | Docker | Why `${VAR:?msg}` and a git-ignored `.env`? What goes wrong without each? | P0-T2 quiz Q2 partial (notes p0-t2 Q6) |
| 2026-12-02 | Docker | After `down -v` + `up`, Postgres is healthy but empty: why doesn't healthy help, and how do you protect data? | P0-T2 quiz Q3 partial (notes p0-t2 Q6) |
| 2026-12-06 | Swagger | Why is Swagger UI useful on local but dangerous on prod? (both halves) | P0-T3 3e check question 1 partial (notes p0-t3 Q23) |
| 2026-12-06 | Time | Why inject a `Clock` instead of calling `Instant.now()`? Answer in your own words | P0-T3 3e check question 2 copied from the explanation (notes p0-t3 Q23) |
| 2026-12-06 | Config | `@ConfigurationProperties` + `@Validated` vs `@Value`; what did `hold-ttl: 10` do? | P0-T3 quiz Q1 answered by Claude (notes p0-t3 Q25) |
| 2026-12-06 | Testing | Why both a no-database `test` profile and Testcontainers integration tests? | P0-T3 quiz Q2 answered by Claude (notes p0-t3 Q25) |
| 2026-12-06 | Flyway | Edited applied migration, CI green, prod won't start: why, why CI missed it, what to do | P0-T3 quiz Q3 answered by Claude (notes p0-t3 Q25) |
| 2026-12-06 | CI | Workflow vs job vs step vs runner (where does the trigger belong?) | P0-T4 quiz Q1 partial (notes p0-t4 Q5) |
| 2026-12-06 | CI | Why pin action versions and verify tool checksums? Name the supply-chain risk | P0-T4 quiz Q2 partial (notes p0-t4 Q5) |
| 2026-12-06 | CI | Main goes red with no new push: name 3 causes (incl. merge skew) | P0-T4 quiz Q3 partial (notes p0-t4 Q5) |
| 2026-12-06 | Architecture | Why does seat inventory live in booking, not catalog? (the transaction reason) | P0-T5 check question 2 partial (notes p0-t5 Q2) |
| 2026-12-06 | Auth | Why must access tokens be short-lived? (what can't you do with a JWT?) | P1-T1 check question 1 partial (notes p1-t1 Q1) |
| 2026-12-06 | Auth | Passwords: slow salted hash; refresh tokens: fast SHA-256. Why the difference? | P1-T1 check question 2 partial (notes p1-t1 Q2) |
| 2026-12-07 | Auth | Why must "wrong password" and "unknown email" give the same response AND the same timing? | P1-T1 1b check question 2 partial (notes p1-t1 Q14) |
| 2026-12-07 | Auth | Reuse of a rotated refresh token: why revoke the WHOLE family, not just reject the request? (who holds the newest token?) | P1-T1 1c check question 2 partial (notes p1-t1 Q17) |
| 2026-12-09 | Auth | Stolen refresh token replayed after you refreshed: what happens to the rows (revoked, not deleted) and WHY are you logged out too? | P1-T1 quiz Q1 partial (notes p1-t1 Q31) |
| 2026-12-09 | Auth | The revoke was lost: rollback on RuntimeException, `noRollbackFor`, and why the caller must NOT be @Transactional (outermost decides) | P1-T1 quiz Q2 partial (notes p1-t1 Q31) |
| 2026-12-09 | Auth | CSRF: the attacker never READS the cookie, it makes your browser USE it. Why is Bearer exempt? Origin check vs double-submit: one attack each stops alone | P1-T1 quiz Q3 not yet (notes p1-t1 Q31) |
| 2026-12-11 | Social login | Why no token in the `/auth/callback` URL; how does the SPA get its access token? What lands in `users.email` if `email_verified` is missing? | P1-T2 quiz Q1 answered by Claude (notes p1-t2 Q29) |
| 2026-12-11 | Social login | Two filter chains: first-match rule, what if the API chain is first, IF_REQUIRED vs STATELESS | P1-T2 quiz Q2 answered by Claude (notes p1-t2 Q29) |
| 2026-12-11 | Account linking | Unverified provider email matching a local user: what happens and why (takeover, NULL email)? Why a link adds a row | P1-T2 quiz Q3 answered by Claude (notes p1-t2 Q29) |
| 2026-12-11 | Account linking | Blocked user via Google: why the check is in the social service, why the link is rolled back | P1-T2 quiz Q4 answered by Claude (notes p1-t2 Q29) |
| 2026-12-11 | OIDC | Microsoft multi-tenant issuer: why no exact check, what we check instead (shape + tid) | P1-T2 quiz Q5 answered by Claude (notes p1-t2 Q29) |
| 2026-12-13 | Ownership / IDOR | Why do "someone else's id" and "id that doesn't exist" give the SAME response by construction (owner in the WHERE → 0 rows), and why does that matter? | P1-T3 3c check Q1 partial: why-it-matters right, mechanism missing (notes p1-t3 Q12) |
| 2026-12-13 | Stateless tokens | Session revoked at 10:00, access token issued 9:55: works until when, and WHY can't the server stop it sooner? | P1-T3 3c check Q2: time right, reason missing (notes p1-t3 Q12) |
| 2026-12-13 | Authorization | Say the 30-second interview line for RBAC + ownership from memory (roles vs ownership, DB → token → authorities, owner in the query, 404, matrix + two-user test) | P1-T3 card section 7 written by Claude at the learner's request |
| 2026-12-13 | Method security | Valid token → `@PreAuthorize("hasRole('ORGANIZER')")`: walk the chain from the `roles` claim to 200 or 403 (decoder, converter, SecurityContext, proxy, handler) | P1-T3 quiz Q1 answered by Claude (notes p1-t3 Q15) |
| 2026-12-13 | Stateless tokens | Roles in the token vs per-request lookup: gain, cost, and how to make a removed admin lose access immediately | P1-T3 quiz Q2 answered by Claude (notes p1-t3 Q15) |
| 2026-12-13 | IDOR | `findById(id)` + `hasRole('USER')` on `GET /bookings/{id}`, matrix green: what's wrong, the attack, the fix, the test that catches it | P1-T3 quiz Q3 answered by Claude (notes p1-t3 Q15) |
| 2026-12-21 | Optimistic locking | Alice and Bob edit version 3; Alice saves (v4); Bob sends If-Match: 3. Name the problem this prevents, what Bob gets, and what Bob does next | P1-T4 4b check question 1 partial: missing the term "lost update" and the reload-and-retry step (notes p1-t4 Q12) |
| 2026-12-26 | JPA | Service never calls save() but the title changes in the DB: why, and what SQL exactly? | P1-T4 quiz answered by Claude (notes p1-t4 Q29) |
| 2026-12-26 | Optimistic locking | Two editors from version 3: what does each get back, and which two guards prevent the lost update? | P1-T4 quiz answered by Claude (notes p1-t4 Q29) |
| 2026-12-26 | Batching | Why no batching with IDENTITY; what we did; drill numbers and why 7x not 50x | P1-T4 quiz answered by Claude (notes p1-t4 Q29) |
| 2026-12-26 | Modules | show_seats in booking with no FK to shows: why, and how is "no show without seats" still guaranteed? | P1-T4 quiz answered by Claude (notes p1-t4 Q29) |
| 2026-12-26 | Security | Bob POSTs a show to Alice's event: status, why not 403, where decided | P1-T4 quiz answered by Claude (notes p1-t4 Q29) |
| 2026-12-26 | JPA modelling | Venue sections via @OneToMany + cascade, but Show stores eventId: why the different choice? | P1-T4 quiz answered by Claude (notes p1-t4 Q29) |
| 2026-12-28 | N+1 | What is N+1; the drill numbers; the fix per use case (fetch join, projection, IN query, batch size); how a test guards it | P1-T5 quiz answered by Claude (notes p1-t5 Q13) |
| 2026-12-28 | Pagination | Keyset vs offset: the two problems keyset fixes, the cursor contents and validation, what you give up | P1-T5 quiz answered by Claude (notes p1-t5 Q13) |
| 2026-12-28 | Indexing | Bulk import, then search does a Seq Scan despite the GIN index: cause, how to confirm, fix, prevent | P1-T5 quiz answered by Claude; learner wrote no predictions in the EXPLAIN drill (notes p1-t5 Q12, Q13) |
