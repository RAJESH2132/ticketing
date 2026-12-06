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
