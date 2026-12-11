# OAuth2, OpenID Connect and PKCE, from zero

A beginner's guide for P1-T2. No prior knowledge assumed. Read it top to bottom once; then use
sections 4 and 9 as a reference while we build.

---

## 0. The one-paragraph answer

**OAuth2, OpenID Connect (OIDC) and PKCE are not three alternatives. They are three layers that
stack on top of each other**, like this:

```
┌────────────────────────────────────────────────────────────────┐
│ PKCE            a safety add-on for one step of the flow       │  "prove you started it"
├────────────────────────────────────────────────────────────────┤
│ OpenID Connect  adds LOGIN: "who is this person?"  → ID token  │  authentication
├────────────────────────────────────────────────────────────────┤
│ OAuth2          the base: "may this app access X for me?"      │  authorization
│                 → access token                                 │
└────────────────────────────────────────────────────────────────┘
```

"Login with Google" = **OIDC** (which runs **on top of OAuth2**), protected with **PKCE**.

---

## Recap on one page (what clicked on 2026-12-10, from notes p1-t2 Q6-Q9)

```
User clicks "Login with Google"
 1. Spring makes a one-time secret V (code_verifier) and its fingerprint C = SHA-256(V)
 2. browser → Google with: client_id (our app's public name), state, nonce, C
 3. user logs in AT Google; Google remembers "this login goes with fingerprint C"
 4. Google → browser → our app:  ?code=X (one-time ticket) &state=...
 5. our server → Google directly: code X + V + client_id + client_secret
       Google checks SHA-256(V) == C (PKCE) and the client secret
 6. Google returns JSON: id_token (WHO: sub, email, email_verified) + access_token (not needed)
 7. Spring validates the id_token (signature, iss, aud, exp, nonce)
 8. OUR code: find/create the user by (provider, sub), set the rt cookie, redirect to the frontend
 9. frontend calls /auth/refresh → OUR access token
```

| Value | Made by | Browser sees it? | Used in | Lives |
| --- | --- | --- | --- | --- |
| `client_id` | Google, once (app registration) | yes | steps 2, 5 | years |
| `client_secret` | Google, once | **no** (server only, from env) | step 5 only | months/years |
| `code_verifier` V | Spring, per login | **no** | step 5 only | seconds |
| `code_challenge` C | Spring, per login | yes | step 2 | seconds |
| `code` X | Google, per login | yes | steps 4 → 5 | ~1 minute, one use |
| `id_token` | Google, per login | no | steps 6-8 | we read it once |

- Google never knows V in advance: it remembers only C, and checks the V we send at the swap.
- Spring does steps 1-7 automatically; we never type or store V or the code. Our code is step 8.
- Real Google/Microsoft = configuration only (client id/secret from env, `real-oidc` profile).

---

## 1. Clearing up the common belief: "OAuth gives a JWT to log in"

That sentence mixes up three separate things. Here they are pulled apart:

| Belief | Reality |
| --- | --- |
| "OAuth is for login" | **Plain OAuth2 is not login.** It answers "may this app read my Google Calendar?" It hands the app an **access token** for an API. It does not, by itself, tell the app *who you are* in a standard way. |
| "OAuth gives a JWT" | OAuth2 does not say what an access token looks like. It may be a JWT, or a random string. Google's access tokens are **not** JWTs. |
| "So where does the login JWT come from?" | From **OpenID Connect**: it adds an **ID token**, which is always a JWT, signed by the provider, saying "this is user `sub` = 1098..., email ..., verified ...". *That* is the login part. |

And in our project there is a **third** kind of token, our own:

| Token | Made by | Says | Who uses it |
| --- | --- | --- | --- |
| Google's **access token** | Google | "this app may call Google APIs for this user" | only Google's APIs. We barely use it (Spring may call Google's userinfo with it). |
| Google's **ID token** (JWT) | Google | "this person is Google user `sub`, email ..., verified ..." | **us, once**, to learn who logged in. Then we throw it away. |
| **Our** access token (JWT, P1-T1) + `rt` cookie | **us** | "this is ticketing user `id`, roles ..." | our frontend, on every API call |

**Key insight:** after Google tells us *who* you are, we **don't** use Google's tokens for our API.
We issue our own (the same ones as password login in P1-T1). Google is only the "ID check at the
door".

### How Clerk fits
With Clerk you never saw this because **Clerk did the whole dance for you**:
```
your app ──▶ Clerk ──(OIDC + PKCE)──▶ Google
your app ◀── Clerk's own session JWT ◀── Clerk checked Google's ID token
```
Clerk was the OAuth2 **client** toward Google, kept the users table, did account linking, and gave
your app *its own* JWT. **In P1-T2 we build what Clerk did.** Mapping:

| In Clerk | In our project |
| --- | --- |
| "Enable Google" in the dashboard | client registration in `application.yml` (client id + secret from env) |
| Clerk's hosted sign-in | Spring Security `oauth2Login()` + Google's login page |
| Clerk's user list | our `users` + `user_identities` tables |
| Clerk "account linking" settings | our linking rules (ADR-007) |
| Clerk session token / `getToken()` | our access token from `/auth/refresh` (P1-T1) |
| Clerk's JWKS for verifying its JWTs | our `/.well-known/jwks.json` (P1-T1) |

---

## 2. The cast: who is who

OAuth2 gives fixed names to the players. In "Login with Google" on our site:

| OAuth2 name | Plain words | In our project |
| --- | --- | --- |
| **Resource owner** | the human, who owns the account | you |
| **User agent** | the browser | your browser |
| **Client** | the app that wants access / wants to know who you are | **our backend** (ticketing-app) |
| **Authorization server** (in OIDC also called **OpenID Provider, OP**) | the service that logs you in and issues tokens | Google, Microsoft (and mock-oauth2-server in tests) |
| **Resource server** | an API that accepts access tokens | Google's APIs for Google's tokens; **our API** for our tokens |

### Words you will see everywhere
| Term | Meaning |
| --- | --- |
| **client_id** | public name of our app at Google, e.g. `1234-abc.apps.googleusercontent.com` |
| **client_secret** | our app's password at Google. Server-side only, from an env variable, never committed. |
| **redirect_uri** | where Google sends the browser back to, e.g. `http://localhost:8080/login/oauth2/code/google`. Must be **registered exactly** at Google; anything else is refused. |
| **scope** | what we ask for. For login: `openid` (turns on OIDC), `email`, `profile`. |
| **consent** | the "ticketing wants to see your email" screen Google shows |
| **authorization code** | a short-lived, one-time ticket Google gives the browser to bring back to us |
| **access token** | key for calling an API (Google's) |
| **refresh token** (provider's) | Google's long-lived token to get new Google access tokens. We don't ask for it; don't confuse with OUR `rt`. |
| **ID token** | OIDC's JWT about who you are |
| **claims** | the fields inside a JWT: `sub`, `email`, `iss`, ... |
| **issuer (`iss`)** | who made the token: `https://accounts.google.com` |
| **audience (`aud`)** | who the token is for: **our client_id** |
| **discovery document** | `https://accounts.google.com/.well-known/openid-configuration`: a JSON listing all of Google's URLs (authorize, token, JWKS, userinfo). Spring reads it so we don't hard-code URLs. |
| **JWKS** | Google's public keys, used to check the ID token's signature (same idea as our own JWKS in P1-T1) |
| **userinfo endpoint** | an API returning profile claims, called with the access token |

---

## 3. An analogy: the hotel and the ID check

- **OAuth2** is a **valet key**: you give the parking valet a key that starts the car but can't
  open the boot. The valet gets *limited access* to *your* thing. Nobody checks who the valet is.
- **OIDC** is the **passport check at a hotel front desk** done by a trusted partner: the partner
  (Google) looks at your passport and hands the hotel (us) a **signed note**: "this guest is
  person #1098, email ana@..., email verified". The hotel trusts the note because of the
  signature, then gives you **its own room key card** (our tokens).
- **PKCE** is a **claim ticket with a tear-off stub**: when the hotel sends you to the partner, it
  keeps the stub; the partner only honours the ticket when the hotel shows the matching stub.
  Someone who steals your ticket on the way has no stub.

---

## 4. The full flow, step by step (authorization code + OIDC + PKCE)

This is exactly what happens when you click "Login with Google" in our app. Spring Security does
steps 2, 5, 6 and 7 for us; we write step 8.

```
 Browser                    Our backend (client)                    Google (OP)
    │  1. click "Login with Google"                                       │
    │  GET /oauth2/authorization/google ──▶│                               │
    │                                      │ 2. generate:                  │
    │                                      │    state  = random            │
    │                                      │    nonce  = random            │
    │                                      │    code_verifier V = random   │
    │                                      │    code_challenge C = SHA256(V)
    │                                      │    remember state, nonce, V   │
    │                                      │    (session, ADR-006)         │
    │ ◀──────── 302 Location: https://accounts.google.com/o/oauth2/v2/auth?…
    │  3. browser goes to Google ─────────────────────────────────────────▶│
    │                                      │          4. you log in,       │
    │                                      │             accept consent    │
    │ ◀──────── 302 Location: http://localhost:8080/login/oauth2/code/google?code=X&state=…
    │  GET /login/oauth2/code/google?code=X&state=… ─▶│                    │
    │                                      │ 5. state == remembered state? │
    │                                      │ 6. POST https://oauth2.googleapis.com/token
    │                                      │    code=X, code_verifier=V,   │
    │                                      │    client_id, client_secret ─▶│
    │                                      │ ◀── { access_token, id_token }│
    │                                      │ 7. validate the ID token      │
    │                                      │ 8. OUR code: find/create user │
    │                                      │    set rt cookie              │
    │ ◀──────── 302 Location: http://localhost:5173/auth/callback          │
    │  9. frontend: POST /api/v1/auth/refresh (cookie) ─▶│                 │
    │ ◀──────── 200 { accessToken: OUR JWT }             │                 │
```

### Step 2–3: the authorization request (what the URL looks like)
```
https://accounts.google.com/o/oauth2/v2/auth
  ?response_type=code                         ← "give me an authorization code" (the code flow)
  &client_id=1234-abc.apps.googleusercontent.com
  &redirect_uri=http://localhost:8080/login/oauth2/code/google
  &scope=openid%20email%20profile             ← "openid" turns OAuth2 into OIDC
  &state=k3J9xQ...                            ← anti-CSRF, we check it in step 5
  &nonce=Z8pLm2...                            ← Google copies it into the ID token, checked in step 7
  &code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM   ← SHA-256 of the secret V
  &code_challenge_method=S256
```
Nothing secret is in this URL: `state`, `nonce` and the **hash** C are fine to be seen. The secret
V stays on our server.

### Step 4–5: Google sends the browser back
```
http://localhost:8080/login/oauth2/code/google?code=4/0AY0e-g7...&state=k3J9xQ...
```
The `code` is **one-time** and **short-lived** (Google: minutes). On its own it is not enough to get
tokens: you also need V (PKCE) and the client secret.

### Step 6: the token request (server to server, the browser never sees it)
```
POST https://oauth2.googleapis.com/token
Content-Type: application/x-www-form-urlencoded

grant_type=authorization_code
&code=4/0AY0e-g7...
&redirect_uri=http://localhost:8080/login/oauth2/code/google   ← must match step 2 exactly
&client_id=1234-abc.apps.googleusercontent.com
&client_secret=<our client secret>                              ← from env, never in git
&code_verifier=dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk      ← the secret V (PKCE)
```
Google computes SHA-256(V) and compares it with the C from step 2. Match → tokens:
```json
{
  "access_token": "<opaque string>",       // for Google APIs, NOT a JWT
  "id_token": "<header>.<payload>.<signature>",   // the OIDC JWT (starts with eyJ...)
  "expires_in": 3599,
  "token_type": "Bearer",
  "scope": "openid email profile"
}
```

### Step 7: inside the ID token, and the checks
Decoded payload of the `id_token`:
```json
{
  "iss": "https://accounts.google.com",        // must be Google
  "aud": "1234-abc.apps.googleusercontent.com", // must be OUR client_id
  "sub": "109876543210987654321",              // the person's permanent Google id
  "email": "ana@gmail.com",
  "email_verified": true,
  "name": "Ana Silva",
  "nonce": "Z8pLm2...",                         // must equal the nonce from step 2
  "iat": 1797000000,
  "exp": 1797003600                             // must be in the future
}
```
Validation checklist (Spring's `OidcIdTokenValidator` + decoder do all of these):
1. **Signature** verified with Google's public key from its **JWKS** (by `kid`), like our own JWT
   check in P1-T1.
2. **`iss`** is Google's issuer.
3. **`aud`** contains our client_id (a token Google made for *another* app must not work here).
4. **`exp`** not passed (and `iat` sensible).
5. **`nonce`** equals the one we generated.

### Step 8: our part
Find or create the user by **(provider = GOOGLE, sub = 1098...)**, apply the linking rules
(ADR-007), set our `rt` cookie, invalidate the short session, and redirect to the frontend callback
page. **No token in the redirect URL.**

### Step 9: the frontend gets our access token
The callback page calls `POST /api/v1/auth/refresh` (with the cookie, CSRF header and Origin from
P1-T1) and receives **our** access token, exactly like after a password login.

---

## 5. The three safety values: what each one stops

### `state`: stops **login CSRF**
**Attack without it:** the attacker starts a Google login with *their own* Google account, stops
before step 4's redirect, and copies the callback URL (`...?code=ATTACKER_CODE`). They make *your*
browser open it (a hidden image or link). You are now logged in to **the attacker's** account on
our site, without noticing. Anything you then save (your card, your address) goes into the
attacker's account.
**With `state`:** our server only accepts a callback whose `state` matches the value it stored **in
your browser's session**. The attacker's URL carries the attacker's state → rejected.

### `nonce`: stops **ID-token replay**
**Attack without it:** someone obtains an old valid ID token (a log, a previous response) and feeds
it into a new login.
**With `nonce`:** we generate a fresh random value per login; Google copies it into the ID token;
we accept only an ID token carrying *this login's* nonce.

### PKCE (`code_verifier` / `code_challenge`): stops **code interception**
**Attack without it:** the one-time `code` travels in a URL through the browser. It can leak: a
malicious browser extension, a mobile app registered for the same redirect scheme, a proxy log.
Whoever has it races to exchange it for tokens.
**With PKCE:** at the start we sent only `C = SHA256(V)`. At the token step Google demands `V`
itself. `V` never left our server, and you can't compute V back from C (a hash is one-way). A
stolen code is useless.

> PKCE ("pixie") = Proof Key for Code Exchange. It was invented for mobile apps (which can't keep a
> client secret), but OAuth 2.1 recommends it for **every** client, including servers like ours.
> Spring Security can enable it for our confidential client too.

| Value | Created | Sent in step 2 | Checked in | Stops |
| --- | --- | --- | --- | --- |
| `state` | step 2, random | yes (plain) | step 5, by us | login CSRF |
| `nonce` | step 2, random | yes (plain) | step 7, inside the ID token | ID-token replay |
| `code_verifier` V | step 2, random secret | **no**, only its hash C | step 6, by Google | stolen authorization code |

---

## 6. Other OAuth2 flows (so the names don't confuse you)

| Flow ("grant type") | What it's for | Use it? |
| --- | --- | --- |
| **Authorization code (+ PKCE)** | a user logs in through a browser | **yes, this one** |
| Implicit | old: tokens directly in the URL fragment | **no**, deprecated (tokens in URLs) |
| Resource owner password | the app collects the user's Google password | **no**, deprecated (defeats the point) |
| Client credentials | service-to-service, no user (e.g. booking-service calling payment-service) | later, maybe in Phase 4 |
| Device code | TVs and CLIs without a browser ("enter this code at google.com/device") | not for us |
| Refresh token grant | get a new access token from a refresh token | Google offers it; we use **our own** refresh flow instead |

---

## 7. Google vs Microsoft: the differences that matter to us

| | Google | Microsoft (Entra ID / personal accounts) |
| --- | --- | --- |
| Issuer (`iss`) | always `https://accounts.google.com` | **per tenant**: `https://login.microsoftonline.com/{tenant-id}/v2.0`; with the multi-tenant `common` endpoint the `iss` differs per organisation, so a fixed-issuer check must be configured deliberately |
| Email | `email` + `email_verified` | may be **missing**; may be unverified (work accounts); `preferred_username` looks like an email but isn't guaranteed |
| Stable id | `sub` | `sub` (per app) and `oid` (per tenant user) |
| Our rule | key on `sub`, link only if `email_verified` | key on `sub`, never trust the email as verified unless the claim says so |

---

## 8. In our project: what Spring does and what we write

| Part | Who |
| --- | --- |
| Discovery, building the authorize URL, `state`, `nonce`, PKCE | Spring Security `oauth2Login()` |
| Storing them between step 2 and step 5 | Spring, in a short session on a separate chain (ADR-006) |
| Checking `state`, exchanging the code, validating the ID token | Spring |
| Client registrations (client id/secret from env; mock server under `mock-oidc`) | **us**, config |
| Find/create user by (provider, sub), linking rules, email NULL rules | **us** (ADR-007), learner-written |
| Set the `rt` cookie, redirect to the frontend, invalidate the session | **us**, success handler |
| Friendly error when the provider is down or the user cancels | **us**, failure handler |
| Tests against a fake Google/Microsoft | **mock-oauth2-server** container (already in Compose for local dev) |

**mock-oauth2-server** is a small real OIDC provider for testing: it has a discovery document,
JWKS, an authorize endpoint and a token endpoint, and lets the test choose the claims (`sub`,
`email`, `email_verified`). Our code can't tell it from Google, which is the point.

---

## 9. Interview questions, with short answers

1. **OAuth2 vs OIDC?** OAuth2 is delegated authorization (access token for an API). OIDC is an
   identity layer on top: adds the `openid` scope, the ID token (a signed JWT about the user),
   discovery and userinfo. Login = OIDC.
2. **Why the authorization code flow and not tokens in the redirect?** URLs leak (history, logs,
   `Referer`); the code is one-time, short-lived and useless without the client secret and PKCE
   verifier, and the token exchange happens server to server.
3. **What do `state`, `nonce` and PKCE protect against?** Login CSRF; ID-token replay; stolen
   authorization codes.
4. **What do you validate in an ID token?** Signature (JWKS), `iss`, `aud` = our client id, `exp`,
   `nonce`.
5. **Why not identify users by email?** Emails change, get recycled, and unverified ones can be
   claimed by anyone → account takeover. Use (provider, `sub`); link on a verified email only.
6. **Do you use Google's access token for your own API?** No. Google proves who the user is; then
   we issue our own short-lived JWT and refresh cookie.
7. **Where is the client secret?** Only on the server, from environment variables; never in the
   frontend, never in git.

---

## 10. Self-check (answer out loud)

1. Which of the three tokens in section 1 does our frontend send to our API?
2. Which value never leaves our server during the whole flow, and why does that matter?
3. The callback arrives with a valid `code` but a `state` we never issued. What happened, and what
   do we do?
4. An ID token has `aud` = some other app's client id. Valid signature, valid `exp`. Accept it?
5. What did Clerk do for you that we now have to do ourselves? Name three things.
