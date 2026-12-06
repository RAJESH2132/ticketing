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
