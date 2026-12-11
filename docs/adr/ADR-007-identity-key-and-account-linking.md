# ADR-007: Identities keyed by (provider, subject); link only on a verified email; email nullable

- **Status:** Accepted
- **Date:** 2026-12-10
- **Task:** P1-T2 (Google and Microsoft login)

## Context

From P1-T2 a person can sign in with a password (local), Google or Microsoft, or several of them.
We must decide (a) how we recognise the same person on the next login, (b) when a social login may
attach to an **existing** account, and (c) what a social-only account stores as its email.

Facts that drive the decision:

- Every OIDC provider gives each person a **subject** (`sub`): stable, never reused, unique per
  provider. (Microsoft also has `oid`, the object id in the tenant; we use `sub` from the ID token,
  which is stable for our app registration.) The pair **(provider, subject)** identifies a person.
- An **email is not an identity**: people change it; companies recycle it after someone leaves;
  some providers let users type any email without proving they own it.
- **Google** sends `email_verified`. **Microsoft** may send no `email` claim at all, or one that is
  not verified (work accounts can have unverified emails), and issues a tenant-specific `iss`.
- Today `users.email` is `NOT NULL` and `UNIQUE` (V2), which fits local accounts only.

**The attack this must stop (account takeover by unverified email):** the attacker creates an
account at some provider using *your* email, without proving it. They click "Login with ..." on
our site. If we linked by email, their provider identity would be attached to *your* account, and
from then on they would log in as you with their own provider password.

## Decision

1. **New table `user_identities`** (SPEC 5): `id`, `user_id` → `users`, `provider` (`LOCAL`,
   `GOOGLE`, `MICROSOFT`), `provider_subject`, `email` (as the provider sent it, may be NULL),
   `email_verified`, `created_at`; **UNIQUE (provider, provider_subject)**; index on `user_id`.
2. **Recognition:** on every social login, look up **(provider, subject)**. Found → that user.
   Never look up by email first.
3. **Linking rules for an unknown (provider, subject):**

   | Provider says | An existing user has that email? | Result |
   | --- | --- | --- |
   | email **verified** | yes | **link**: new identity row on the existing user |
   | email **verified** | no | **new user** with that email + identity |
   | email **unverified** | yes | **new separate user, email NULL** + identity (the existing account is untouched) |
   | email **unverified** | no | new user, **email NULL** + identity (email kept on the identity only) |
   | **no** email | – | new user, **email NULL** + identity |

4. **`users.email` becomes nullable** (migration V4). It holds only an email we trust: one typed at
   local registration, or one a provider marked as verified. An unverified provider email is stored
   **only on the identity row**, with `email_verified = false`. The UNIQUE constraint stays:
   Postgres allows many NULLs in a UNIQUE column, so it still means "one account per email".
5. A blocked or deleted user (`status ≠ ACTIVE`) gets no tokens, whichever way they sign in.

## Why email NULL instead of storing the unverified email on the user

If we stored an unverified `victim@mail.com` on the attacker's new account, the UNIQUE constraint
would make the email "taken": the **real owner** could then never register locally with their own
address (409), and a later "forgot password" by email would reach the wrong account. Keeping only
trusted emails in `users.email` prevents both.

## Alternatives considered

| Option | Why not (now) |
| --- | --- |
| Link by email always | The account-takeover attack above. |
| Never link automatically (always a separate account) | Safe, but a person who registered locally and later clicks "Login with Google" with the same verified address would get a second, empty account. Verified-email linking is the industry norm (it is what major identity platforms do by default). |
| Keep `email NOT NULL` and add a **complete-profile step** (ask for an email, verify it by mail) | Cleaner data, but needs a pending-account state, a verification-email flow and a frontend page before the frontend exists. Can be added on top of this decision later (P1-T11): the step would fill the NULL email after verification. |
| Treat Microsoft's `email` (or `preferred_username`) as verified | Not reliable for work accounts; key on the subject instead. |

## Consequences

- Code that needs a user's email (notifications, Phase 3) must handle **NULL**: no email → no mail,
  or ask the user to add one.
- Local login is unaffected: `findByEmailIgnoreCase` never matches a NULL email.
- A user can end up with several identities (GOOGLE + MICROSOFT, plus their password) on one
  account. `LOCAL` exists in the enum per SPEC 5, but P1-T2 writes no `LOCAL` rows: local login
  keeps using `users.email` + `password_hash` as in P1-T1.
- Account merging by the user ("connect my Microsoft account" while logged in) is a separate,
  explicit feature and not part of P1-T2.
