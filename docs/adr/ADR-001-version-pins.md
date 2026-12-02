# ADR-001: Pin all versions in the parent POM

- **Status:** Accepted
- **Date:** 2026-12-01 (images added 2026-12-02, P0-T2)
- **Task:** P0-T1 Repo and build

## Context

<!-- Filled in by Claude: the facts. -->

The project is a Maven multi-module build (`libs/shared`, `apps/ticketing-app`, later more
services). If each module chose its own library and tool versions, two modules could bring
different versions of the same jar. That compiles, but at runtime only one jar is loaded, which
leads to `NoSuchMethodError` or silent bugs. We saw this in Drill 2: SLF4J 1.7 next to Logback 1.6
would have given a NOP logger with no error. SPEC section 3 requires pinning versions at project
start and recording them here.

Pinned versions as of 2026-12-01:

| Area | Item | Version | Where it's pinned |
| --- | --- | --- | --- |
| Language | Java (compile, test, Maven's JVM) | 21 | `java.version` property, enforcer, toolchains |
| Build | Maven (via wrapper, SHA-256 checked) | 3.9.16 | `.mvn/wrapper/maven-wrapper.properties` |
| Build | Maven wrapper scripts | 3.3.4 | `mvnw`, `mvnw.cmd` |
| Framework | Spring Boot (parent + BOM) | 4.2.0 | root `pom.xml` `<parent>` |
| Test | ArchUnit (`archunit-junit5`) | 1.5.1 | `archunit.version` |
| Test | JUnit 5, AssertJ, Mockito | from the Spring Boot BOM | not pinned by us |
| Gate | maven-enforcer-plugin | 3.7.0 | `maven-enforcer-plugin.version` |
| Gate | maven-toolchains-plugin | 3.3.0 | `maven-toolchains-plugin.version` |
| Gate | spotless-maven-plugin | 3.12.0 | `spotless-maven-plugin.version` |
| Gate | google-java-format | 2.0.0 | `google-java-format.version` |
| Gate | maven-checkstyle-plugin | 3.6.0 | `maven-checkstyle-plugin.version` |
| Gate | Checkstyle | 14.5.0 | `checkstyle.version` |
| Gate | jacoco-maven-plugin | 0.8.16 | `jacoco-maven-plugin.version` |
| Packaging | spring-boot-maven-plugin | from the Spring Boot parent (4.2.0) | not pinned by us |
| Hook | gitleaks (local install, not in the POM) | 8.30.1 | developer machine; CI pins it in P0-T4 |
| Local infra | PostgreSQL image | `postgres:18.7-alpine` | `infra/compose/docker-compose.yml` |
| Local infra | Redis image | `redis:8.12.0-alpine` | `infra/compose/docker-compose.yml` |
| Local infra | Mailpit image | `axllent/mailpit:v1.34.1` | `infra/compose/docker-compose.yml` |
| Local infra | mock-oauth2-server image | `ghcr.io/navikt/mock-oauth2-server:7.0.2` | `infra/compose/docker-compose.yml` |

Container images follow the same rule as Maven versions: an exact tag, never `latest`. Postgres
18 changed its data directory (`/var/lib/postgresql/18/docker`; the volume mounts at
`/var/lib/postgresql`), so a Postgres major upgrade needs `pg_upgrade` and its own decision,
not just a new tag.

Not added yet: Spring Cloud, Resilience4j and Testcontainers. Check their compatibility tables
against Spring Boot 4.2 before adding each one, and add a row here.

## Decision

- **One place for all versions:** the root `pom.xml`. Library versions go in
  `dependencyManagement` and plugin versions in `pluginManagement`; each version is a property
  in `<properties>`.
- **Child modules never write `<version>`.** They declare *what* they use; the parent decides
  *which* version. The parent's own `<dependencies>` stays empty, so nothing leaks into modules
  that don't need it.
- **Spring Boot's BOM first:** the `spring-boot-starter-parent` (4.2.0) supplies tested,
  compatible versions for everything it manages (JUnit, AssertJ, Logback, Jackson...). We pin
  only what it doesn't manage: ArchUnit and the quality-gate plugins.
- **Exact versions only:** no version ranges such as `[1.5,)` and no "latest", so the same
  commit always builds the same way. Maven itself is pinned by the wrapper (with a SHA-256) and
  the JDK by the enforcer and toolchains.
- **The build enforces it:** the enforcer's `dependencyConvergence` fails the build when two
  paths bring different versions of one jar (Drill 2), and `banDuplicatePomDependencyVersions`
  fails it when one POM lists the same dependency twice.

## Alternatives considered

1. **Each module declares its own versions.**
   Rejected: modules drift apart. Two versions of one library compile fine, but only one jar is
   loaded at runtime, so you get `NoSuchMethodError` or silent bugs (the Drill 2 NOP logger).
   Every upgrade would also mean editing every module.
2. **Import the Spring Boot BOM (`<scope>import</scope>`) instead of using it as `<parent>`.**
   This keeps our single `<parent>` slot free, which matters when a company has its own
   corporate parent POM. Rejected for now: we have no corporate parent, and the starter parent
   also gives plugin defaults for free (compiler release, Surefire, `repackage` for the fat
   jar). With an import, we would have to configure all of that ourselves. We'll revisit this if
   a corporate parent ever appears.
3. **Version ranges or "latest" (for example `[1.5,)`).**
   Rejected: the build is no longer reproducible. The same commit can resolve a different
   version tomorrow, so a build that passed yesterday can break today with no code change, and
   a new release (even a compromised one) enters the build without review.

## Consequences

**Good**
- **Upgrades are one line:** change one property or the Spring Boot parent version, and every
  module follows.
- **Reproducible builds:** the same commit gives the same jars on every machine and in CI.
- **Drift fails loudly:** `dependencyConvergence` turns runtime surprises (Drill 2) into a clear
  build error at `validate`.
- **Child POMs stay short:** they only list what they use.

**Bad**
- **Upgrades are manual work:** nothing updates automatically. We have to check for new
  versions ourselves (later: Dependabot or Renovate in CI).
- **The `<parent>` slot is taken** by Spring Boot, so we can't adopt a corporate parent
  without switching to the BOM import (alternative 2).
- **A Spring Boot upgrade moves many libraries at once,** which is a bigger change to test than
  bumping a single library.
- **Convergence can be strict:** sometimes we must add an exclusion or pin a transitive version
  just to satisfy the rule.

## How to upgrade a version

1. Change the one property (or the Spring Boot parent version) in the root `pom.xml`.
2. Run `./mvnw clean verify`; the enforcer catches convergence problems.
3. Update the table above and the date in this ADR.
