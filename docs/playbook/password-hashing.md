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
