# Authentication with JWT Access Tokens

## 1. What and Why

- After login, the client gets a short-lived (15 minutes) **access token**: a JWT signed with
  RS256 and sent on every request as `Authorization: Bearer <token>`. The server checks the
  signature and the claims (`iss`, `aud`, `exp`) without a database lookup, so APIs stay
  stateless and fast.
- The JWT payload is only encoded, never encrypted: anyone can read it, nobody can change it
  without breaking the signature. No secrets in tokens; claims are `sub`, `roles`, `iss`, `aud`,
  `exp`, `jti`.
- RS256 signs with a private key and verifies with a public key, published at
  `/.well-known/jwks.json` with a `kid`; services that only verify can never forge tokens, and
  keys can be rotated.
- Spring Security's filter chain authenticates every request before any controller runs: public
  paths are listed explicitly, everything else needs a valid token, otherwise 401.
- Login never reveals whether an email exists: the same 401 body and about the same response
  time for an unknown email and a wrong password.
