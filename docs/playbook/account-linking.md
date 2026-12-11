# Account Linking (who is this social login?)

## 1. What and Why

- A user may arrive by email + password, by Google, by Microsoft, or several of these. Each way in
  is an **identity**: (provider, provider subject), stored in `user_identities` with
  UNIQUE (provider, provider_subject). One user can own several identities.
- **The identity key is (provider, `sub`), never the email.** Emails change, get reused, and an
  **unverified** email can be typed by anyone.
- Rules on a social login: known (provider, `sub`) → that user. Unknown, and the provider says the
  email is **verified** and it matches an existing user → link to that user. Unknown and
  unverified or no email → a separate account (or a complete-profile step), never a link.
- Microsoft may send no email or an unverified one, and uses tenant-specific issuers; key on its
  subject, not on the email.
- Prevents: **account takeover by unverified email** (an attacker registers your email at some
  provider, unverified, and logs in to us as you).

## 2. Minimal How

Files (paths under `apps/ticketing-app/src/main/`):

| File | Role |
| --- | --- |
| `resources/db/migration/V4__user_identities.sql` | `users.email DROP NOT NULL`; `user_identities` with `UNIQUE (provider, provider_subject)`, index on `user_id`, `email citext`, `email_verified` |
| `identity/internal/domain/Provider`, `UserIdentity` | enum `GOOGLE, MICROSOFT`; entity with `link(userId, provider, subject, email, verified, clock)`; plain `userId` (no `@ManyToOne`) |
| `identity/internal/domain/User.registerSocial` | `register(verifiedEmailOrNull, null /* no password */, displayName, clock)` |
| `identity/internal/infra/UserIdentityRepository` | `findByProviderAndProviderSubject` |
| `identity/internal/application/SocialLoginService` | one `@Transactional` `login`: find → link or create → status check → refresh token |

The rules in code:
```java
@Transactional
public String login(SocialProfile profile, String ip, String userAgent) {
  User user = identities.findByProviderAndProviderSubject(profile.provider(), profile.subject())
      .map(identity -> users.findById(identity.getUserId()).orElseThrow())   // known identity
      .orElseGet(() -> linkOrCreateUser(profile));                            // lazy! not orElse
  if (user.getStatus() != UserStatus.ACTIVE) throw new InvalidCredentialsException(); // rolls back a link
  return refreshTokens.issueForNewLogin(user.getId(), ip, userAgent);
}

private Optional<User> existingUserWithVerifiedEmail(SocialProfile p) {
  if (!p.emailVerified() || p.email() == null) return Optional.empty();   // never link unproven
  return users.findByEmailIgnoreCase(p.email());
}
```
`linkOrCreateUser`: existing → reuse it; else `registerSocial(verified ? email : null,
displayNameFrom(name))`; then always save the identity row (with the provider's email + flag).
The handler maps `email_verified` with `Boolean.TRUE.equals(...)`: missing claim = not verified.

## 3. How It Breaks

| # | Failure | What you'd see |
| --- | --- | --- |
| 1 | Link by email without checking `email_verified` | **account takeover**: attacker's provider account attached to the victim |
| 2 | Store an unverified email on the new user | the real owner gets 409 on registration; password reset mails the wrong account |
| 3 | Always create, never link (B4 state) | `duplicate key value violates unique constraint "uq_users_email"` → 500 |
| 4 | `.orElse(createUser(...))` instead of `orElseGet` | createUser runs for returning users too → unique (provider, sub) violation → nobody can log in twice |
| 5 | Key on email instead of (provider, `sub`) | changed/recycled emails move logins between people |
| 6 | Same `sub` from two providers treated as one person | `sub` is only unique PER provider |
| 7 | Provider sends no name / a very long name | `null value in column "display_name"` / `value too long for type character varying(100)` |
| 8 | Blocked user only checked in password login | a LOCKED user walks back in via "Login with Google" |
| 9 | `if (person.getEmailVerified())` on a missing claim | `NullPointerException` (Microsoft often omits it) |
| 10 | Overwrite the existing user's data on link | provider name replaces the user's own; password lost |

## 4. How To Handle

| # | Guard | Proved by |
| --- | --- | --- |
| 1 | `existingUserWithVerifiedEmail` returns empty unless verified | `should_createSeparateUserWithoutEmail_when_unverifiedEmailMatchesExistingUser`; drill 4 |
| 2 | `verifiedEmailOrNull`; unverified email kept only on the identity row (ADR-007) | `should_storeNoEmailOnUser_when_providerEmailIsNotVerified` |
| 3 | link when verified + match | `should_linkToExistingUser_when_verifiedEmailMatches` (also case-insensitive) |
| 4 | `orElseGet(() -> ...)` (lazy) | `should_returnSameUser_when_sameSubjectLogsInTwice` |
| 5, 6 | `UNIQUE (provider, provider_subject)`; lookup by both | `should_keepProvidersApart_when_googleAndMicrosoftSendTheSameSubject` |
| 7 | `displayNameFrom`: blank → `"User"`, `strip()`, cut to 100 | `should_useFallbackDisplayName_when_providerSendsNoName`, `should_trimAndCutDisplayName_when_providerNameIsTooLong` |
| 8 | status check in `SocialLoginService` (inside the tx → link rolled back) | `should_refuseAndWriteNothing_when_verifiedEmailBelongsToLockedUser`, `should_refuse_when_returningSocialUserWasLocked` |
| 9 | `Boolean.TRUE.equals(...)` | review (handler) |
| 10 | a link only INSERTs an identity row | `should_linkToExistingUser...` asserts password hash + display name unchanged |

## 5. How To Check

```bash
./mvnw test "-Dtest=SocialAccountLinkingIntegrationTest,SocialLoginServiceIntegrationTest" "-Dsurefire.failIfNoSpecifiedTests=false"
docker compose exec postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT u.display_name, u.email::text, i.provider, i.provider_subject, i.email::text AS idp_email, i.email_verified FROM users u LEFT JOIN user_identities i ON i.user_id = u.id ORDER BY u.created_at DESC LIMIT 10;"'
```
(`citext` columns come back as `PGobject` in JDBC: select `email::text` in tests.)

### 5a. Evidence (2026-12-10 / 2026-12-11)

- B4: `SocialLoginServiceIntegrationTest` 3/3 (first run 2 red from a TEST bug: `citext` vs
  `String`; "expected X but was X" = same text, different type).
- 2b red first: `SocialAccountLinkingIntegrationTest` 4 red (`uq_users_email` × 2, NOT NULL
  display_name, varchar(100)), 2 guard tests already green → after the change 6/6; social tests
  14/14.
- 2c: LOCKED users refused, link rolled back (0 identity rows, 0 refresh tokens).

### 5b. Break-it drills

1. **Account takeover by unverified email** (2026-12-11, `local`, curl + psql, notes Q28):
   `victim@drill.test` registered with a password (201). Attacker logs in via Google claiming that
   email with `email_verified: false`, then the real victim with `true`:
   ```
    display_name | user_email        | has_password | provider | provider_subject | idp_email         | email_verified
    Victim       | victim@drill.test | t            | GOOGLE   | real-victim      | victim@drill.test | t
    Eve          |                   | f            | GOOGLE   | eve-attacker     | victim@drill.test | f
   ```
   Eve got her own empty account with email NULL; the victim's account gained a Google identity
   only through the verified email, kept its password (password login afterwards: 200).

## 6. Trade-offs

| Option | Cost |
| --- | --- |
| **Chosen:** auto-link on verified email, else separate account with NULL email (ADR-007) | NULL emails must be handled by mail code (Phase 3); duplicates if a person's emails differ |
| Link by email always | account takeover |
| Never link automatically | safe, but a local user clicking "Login with Google" gets a second empty account |
| `email NOT NULL` + complete-profile step (verify by mail) | cleaner data, needs a pending state + mail flow + frontend page (P1-T11) |
| "Connect account" while logged in (explicit linking) | safest for unverified providers; extra UI; separate feature |
| Trust Microsoft `email`/`preferred_username` as verified | not reliable for work accounts |

Known gap: two FIRST logins with the same new verified email at the same instant can both miss the
lookup; the unique constraint stops the second (an error, never a wrong link). At larger scale:
retry once on that constraint violation, audit-log every link, notify the user by email when a new
provider is linked ("Google was added to your account").

## 7. Interview Line

**30 seconds:** We identify a social login by the pair (provider, subject id), never by email,
because emails change and anyone can type an unverified one. A new Google or Microsoft identity is
attached to an existing account only if the provider proved the email; otherwise it gets its own
account with no email. That stops the classic account takeover where an attacker registers your
address somewhere unverified and logs in as you.

**3 minutes:**
1. **Model:** `users` (the person) + `user_identities` (ways in), `UNIQUE (provider, sub)`; a link
   only inserts an identity row, it never changes the user.
2. **Rules:** known identity → that user; verified + matching email → link; unverified or missing
   → new user with NULL email (the unverified address stays on the identity row only, so the real
   owner can still register or reset by email).
3. **Bugs I saw:** `orElse` instead of `orElseGet` would have run "create user" for returning
   users and broken every second login; blocked users could get in via Google until the status
   check moved into the social service too (inside the transaction, so the link is rolled back).
4. **Proof:** a takeover drill against the running app: the attacker got a separate empty account,
   the victim's verified Google login linked correctly.
5. **Next:** retry on the rare concurrent first-login race; notify users when a provider is linked.
