# Playbook

One card per topic, each with the same 7 sections (template: [`_template.md`](_template.md)):
What and Why · Minimal How · How It Breaks · How To Handle · How To Check (with evidence and
break-it drills) · Trade-offs · Interview Line.

## Phase 0: Foundation

| Card | Task | Topic |
| --- | --- | --- |
| [maven-multi-module](maven-multi-module.md) | P0-T1 | Parent POM, dependency management, wrapper, quality gates |
| [docker-compose-local](docker-compose-local.md) | P0-T2 | Local core stack: health checks, volumes, memory limits |
| [spring-profiles-config](spring-profiles-config.md) | P0-T3 | Profiles, groups, typed and validated configuration |
| [flyway-migrations](flyway-migrations.md) | P0-T3 | Versioned schema migrations, checksums |
| [actuator-health](actuator-health.md) | P0-T3 | Health endpoint, exposure, fail-fast secrets |
| [request-id-logging](request-id-logging.md) | P0-T3 | Request ID filter, MDC, JSON logs |
| [openapi-and-clock](openapi-and-clock.md) | P0-T3 | springdoc (local only), injected UTC `Clock` |
| [ci-github-actions](ci-github-actions.md) | P0-T4 | CI workflow, required checks, branch protection |

Decisions live in [`../adr/`](../adr/); learning questions in [`../notes/`](../notes/).

## Phase 1: Monolith Core

| Card | Task | Topic |
| --- | --- | --- |
| [password-hashing](password-hashing.md) | P1-T1 | bcrypt cost, equal-time login failures |
| [authn-jwt](authn-jwt.md) | P1-T1 | RS256 access tokens, JWKS, validation |
| [refresh-rotation](refresh-rotation.md) | P1-T1 | Rotating refresh tokens, reuse detection, logout, CSRF + Origin |
| [oauth2-oidc-pkce](oauth2-oidc-pkce.md) | P1-T2 | Google/Microsoft login: authorization code, PKCE, state, nonce |
| [account-linking](account-linking.md) | P1-T2 | Identity = (provider, subject); link only on a verified email |
| [rbac-and-ownership](rbac-and-ownership.md) | P1-T3 | Roles, method security, ownership checks, IDOR, 401/403/404 |
| [jpa-entity-lifecycle](jpa-entity-lifecycle.md) | P1-T4 | Entity states, cascade, orphan removal, owning side (in progress) |
| [batch-inserts](batch-inserts.md) | P1-T4 | JDBC batching, why IDENTITY ids defeat it (in progress) |
| [lazy-vs-eager](lazy-vs-eager.md) | P1-T5 | Fetch types, OSIV off, LazyInitializationException |
| [n-plus-one](n-plus-one.md) | P1-T5 | 1 + N queries, fixes, query-count assertions |
| [keyset-pagination](keyset-pagination.md) | P1-T5 | Opaque cursors, limit + 1, stable under inserts |
| [indexing-basics](indexing-basics.md) | P1-T5 | EXPLAIN before/after, selectivity, GIN pending list |
| [seat-map-query](seat-map-query.md) | P1-T6 | One projection query, covering index, show-version ETag |
