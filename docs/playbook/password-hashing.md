# Password Hashing

## 1. What and Why

- Passwords are never stored or logged; only a slow, salted hash (bcrypt) is stored. At login
  the given password is hashed with the stored salt and compared.
- Slow on purpose: a stolen database lets an attacker try only a few thousand guesses per
  second instead of billions. The work factor is tuned by measurement (about 100-300 ms on the
  server).
- A random salt per password means identical passwords get different hashes, so precomputed
  tables and "crack one, crack all" don't work.
- Rules (SPEC 7.4): minimum length 12, no composition rules (no "must contain a symbol");
  long passphrases beat complex short ones.
- Login errors never reveal whether an email exists: the same message and roughly the same
  time for "unknown email" and "wrong password".

## 2. Minimal How

| File (`identity/internal/...`) | Role |
| --- | --- |
| `application/PasswordConfig` | `@Bean PasswordEncoder` = `new BCryptPasswordEncoder(BCRYPT_STRENGTH)`, `BCRYPT_STRENGTH = 12` (measured, drill 1) |
| `api/RegisterRequest` | `@NotBlank @Size(min = 12, max = 72) String password` (72 = bcrypt's byte limit) |
| `application/RegistrationService` | `passwordEncoder.encode(password)` → `User.register(..., hash, ...)` |
| `application/LoginService` | `passwordEncoder.matches(raw, user.getPasswordHash())`; unknown email → `matches(raw, dummyHash)` |
| `resources/db/migration/V2__users.sql` | `password_hash` column; NULL for social-only accounts (P1-T2) |

```java
// LoginService: same work for "unknown email" as for "wrong password"
if (found.isEmpty()) {
  passwordEncoder.matches(password, dummyHash);   // dummyHash made once in the constructor
  throw new InvalidCredentialsException();         // same 401 body as a wrong password
}
```
A bcrypt hash carries everything needed to check it: `$2a$12$<22-char salt><31-char hash>`
(algorithm, cost, salt, hash), so no separate salt column.

## 3. How It Breaks

| # | Failure | What you'd see |
| --- | --- | --- |
| 1 | Fast hash (SHA-256, MD5) or plain text | a leaked table cracked at billions of guesses/second |
| 2 | Cost too low (Spring default 10) | 4x cheaper to attack than cost 12 |
| 3 | Cost too high (14+) | ~1 s per login; a few login requests pin the CPU (DoS) |
| 4 | Unknown email returns early | ~50x faster answer → attackers enumerate registered emails |
| 5 | Different messages for unknown email vs wrong password | enumeration through the body |
| 6 | Passwords longer than 72 bytes | bcrypt silently ignores the rest |
| 7 | Password in logs or a response | leak outside the database |
| 8 | Case-sensitive email lookup on `citext` with a text parameter | duplicate accounts; seen in 1a |

## 4. How To Handle

| # | Guard | Proved by |
| --- | --- | --- |
| 1 | bcrypt via `PasswordEncoder` | `RegisterIntegrationTest` (stored hash starts with `$2`, `matches` true) |
| 2-3 | cost 12 chosen by measurement (232 ms) | `BcryptCostDrillTest` (drill 1) |
| 4 | dummy-hash check for unknown emails | `LoginIntegrationTest.should_takeAboutAsLong_when_emailIsUnknownAsWhenPasswordIsWrong` |
| 5 | one `InvalidCredentialsException` for every case | `LoginIntegrationTest.should_answerIdentically_...` |
| 6 | `@Size(max = 72)` | `RegisterIntegrationTest` (73 characters → 400) |
| 7 | response records without the password; never log request bodies | `RegisterIntegrationTest` (no password in the body) |
| 8 | `existsByEmailIgnoreCase` + unique constraint → 409 | `RegisterIntegrationTest` (same email in capitals → 409) |

## 5. How To Check

### 5a. Evidence (2026-12-06)

- `RegisterIntegrationTest` (real app, Testcontainers Postgres): 201 without password in the
  body; stored `password_hash` starts with `$2` and `BCryptPasswordEncoder.matches` is true; 409
  `EMAIL_TAKEN` for the same email in capitals; 400 for 11 and 73 characters and a bad email.
- Found on the way: the duplicate check was case-sensitive (citext vs a text parameter); the
  unique constraint caught it. Fixed with `existsByEmailIgnoreCase` + constraint violation → 409.
- `./mvnw verify`: `Tests run: 39, Failures: 0`, BUILD SUCCESS.

### 5b. Break-it drills

1. **Measure bcrypt cost** (2026-12-06, `BcryptCostDrillTest`, Ryzen 7 5825U laptop, one hash
   after a warm-up call):
   ```
   cost  8 ->    21 ms
   cost  9 ->    34 ms
   cost 10 ->    55 ms    (Spring's default)
   cost 11 ->   108 ms
   cost 12 ->   232 ms
   cost 13 ->   430 ms
   cost 14 ->   870 ms
   ```
   Each +1 roughly doubles the time (2^cost rounds), for the server and for an attacker alike.
   Target 100-300 ms per hash on the production server → **cost 12** (232 ms here). Cost 10 is
   4x cheaper to attack; cost 14 makes every login wait almost a second and lets a handful of
   login requests pin the CPU (a denial-of-service risk). Re-measure on the real server hardware.

2. **Timing leak without the dummy hash** (2026-12-07, `LoginIntegrationTest`): the timing test
   compares "unknown email" with "wrong password"; without the dummy `matches` call an unknown
   email answers ~50x faster (no bcrypt work), which reveals which emails are registered. With it,
   both take about one bcrypt check.

## 6. Trade-offs

| Option | Cost |
| --- | --- |
| **Chosen:** bcrypt, cost 12 | ~230 ms CPU per login/register; 72-byte limit; well supported in Spring |
| Argon2id | memory-hard (better against GPUs), SPEC-allowed; needs an extra library and memory tuning |
| scrypt / PBKDF2 | fine; PBKDF2 is weaker against GPUs per CPU-second |
| Higher cost | stronger per guess, but slower logins and an easier CPU-exhaustion attack |
| Breached-password check (k-anonymity API) | blocks known leaked passwords; an external call at register (optional in SPEC) |

At scale: rate-limit login (P2-T3) so the slow hash can't be used to burn CPU, re-hash on login
when the cost is raised (`upgradeEncoding`), and consider Argon2id.

## 7. Interview Line

**30 seconds:** We never store passwords, only a bcrypt hash with a random salt, and bcrypt is slow
on purpose: I measured cost 12 at about 230 ms, so a stolen database allows only a few guesses per
second per core instead of billions. Login answers identically for an unknown email and a wrong
password, the same message and the same time, because we run a dummy bcrypt check when the email
doesn't exist.

**3 minutes:**
1. **Mechanism:** `BCryptPasswordEncoder(12)`; the hash string holds algorithm, cost, salt and hash;
   `matches` re-hashes with the stored salt.
2. **Tuning:** measured cost 8-14; each +1 doubles the time; target 100-300 ms → 12.
3. **A failure I saw:** an unknown email answered ~50x faster, leaking which emails exist; fixed
   with a dummy hash computed once at startup, proved by a timing test.
4. **Trade-off:** slower logins and CPU cost versus attacker cost; too high a cost becomes a DoS
   risk, so login needs rate limiting.
5. **At scale:** Argon2id, re-hash on login after raising the cost, breached-password check.
