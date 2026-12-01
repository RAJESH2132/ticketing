# Maven Multi-Module Build

## 1. What and Why

- A parent POM is the single place that owns versions and plugin settings for every module in the project. Child modules point to it with `<parent>`.
- `dependencyManagement` only defines versions; it adds no jar to any classpath. A child module gets a jar only when it declares that dependency itself, without a `<version>` tag, and the version then comes from the parent.
- The parent's `<dependencies>` section is different because everything in it is inherited by every child automatically, so we keep it empty to avoid leaking jars into modules that don't need them.
- The Maven wrapper (`mvnw`) exists so that everyone, including CI, builds with the exact same Maven version without installing Maven themselves. The version is pinned in `.mvn/wrapper/maven-wrapper.properties`.
- Problem this prevents: version drift. Two modules on different versions of one library (for example Jackson) compile fine, but in production only one jar is loaded and the code crashes with `NoSuchMethodError`.

## 2. Minimal How

```
spring-boot-starter-parent 4.2.0      tested versions of ~hundreds of libraries + plugin defaults
  └── pom.xml (ticketing-parent)      our versions, <modules>, quality gates
        ├── libs/shared/pom.xml       library jar, no versions written
        └── apps/ticketing-app/pom.xml  runnable fat jar; depends on shared
mvnw, mvnw.cmd, .mvn/wrapper/maven-wrapper.properties   Maven 3.9.16 + SHA-256
config/checkstyle/checkstyle.xml      style rules a formatter can't fix
.githooks/pre-commit                  gitleaks on staged changes
```

Quality gates, all bound to `./mvnw verify`:

| Gate | Tool | Fails the build when |
| --- | --- | --- |
| Maven version | Enforcer `requireMavenVersion [3.9,)` | Maven is too old |
| Maven's JDK | Enforcer `requireJavaVersion [21,)` | Maven itself runs on JDK < 21 |
| Version drift | Enforcer `dependencyConvergence` | Two paths bring different versions of one jar |
| Compile/test JDK | Toolchains `select-jdk-toolchain [21,22)` | No JDK 21 can be found |
| Formatting | Spotless (google-java-format) | Code isn't formatted (`./mvnw spotless:apply` fixes it) |
| Style | Checkstyle | Star imports, empty catch, TODO, magic numbers... |
| Architecture | ArchUnit `ModuleBoundaryTest` | A module uses another module's `.internal`, or modules form a cycle |
| Coverage | JaCoCo | Report only for now |
| Secrets | gitleaks pre-commit hook | A staged change contains a secret |

## 3. How It Breaks

- **Version drift:** two modules (or two transitive paths) bring different versions of one
  library. It compiles; production loads one jar and crashes with `NoSuchMethodError`, or
  silently loses logging (SLF4J 1.7 next to Logback 1.6).
- **"Works on my machine":** a developer builds with JDK 17 or another Maven version than CI.
- **Boundary erosion:** module A imports `b.internal.SomeRepository`. Java allows it, because
  internal classes must be `public` (notes Q19). Months later the modules can't be split.
- **Module cycles:** A → B → A. No valid build order, and no way to extract either module.
- **Silent security gaps:** the wrapper checksum was skipped because the properties file had
  no final newline (notes Q14).
- **Leaked secrets:** a key committed once stays in Git history forever.

## 4. How To Handle

- All versions live in the parent; children never write `<version>`.
- The enforcer turns drift and the wrong JDK/Maven into immediate, readable failures.
- The wrapper pins Maven and its checksum; the toolchain pins the JDK for compile and tests.
- ArchUnit rules run in every build, and are themselves tested against fixtures with known
  violations (a rule that matches nothing always passes).
- gitleaks blocks the commit. If a secret ever leaks: **rotate it first**, then clean history.

## 5. How To Check

```
./mvnw -v                          # which Maven and JDK the build uses
./mvnw validate                    # POMs are valid; shows the Reactor Build Order
./mvnw verify                      # every gate above
./mvnw spotless:apply              # fix formatting
./mvnw dependency:tree -Dverbose   # where a version comes from
./mvnw help:effective-pom          # what a child really inherits
```

### 5a. Evidence (2026-12-01)

- Reactor order is decided by dependencies, not by `<modules>` order: with
  `apps/ticketing-app` listed first, the build order was still parent → shared → app.
- TDD on the ArchUnit rule: red 1 = `cannot find symbol: class ModuleRules`;
  red 2 = deliberately useless rule → `Tests run: 1, Failures: 1 ... Expecting code to raise
  a throwable`; green = real rule → `Tests run: 6, Failures: 0`.
- Wrapper checksum silently skipped because of a missing final newline; found by testing the
  read loop, fixed, re-tested (notes Q14).
- Full `./mvnw verify`: enforcer rules 0-3 passed, toolchain selected JDK 21,
  0 Checkstyle violations, Spotless clean, 6 tests passed, BUILD SUCCESS.

- gitleaks 8.30.1 hook tested with a fake staged GitHub token (deleted afterwards):
  `RuleID: github-pat ... leaks found: 1`, hook exit code 1 (commit blocked; secret shown
  as REDACTED). With clean staging: `no leaks found`, exit code 0.

- Fat jar: after adding `spring-boot-maven-plugin` to the app POM, `clean verify` shows
  `spring-boot:4.2.0:repackage` after `jar:jar`; the jar contains `JarLauncher`,
  `BOOT-INF/classes/.../TicketingApplication.class` and `BOOT-INF/lib/shared-0.1.0-SNAPSHOT.jar`;
  `java -jar` prints `Started TicketingApplication in 1.598 seconds` and exits (no web server yet).

### 5b. Break-it drills (run by the learner, then record the output here)

1. Production class in `com.ticketing.booking` uses `com.ticketing.payments.internal.X`.
   **Done 2026-12-01 (learner):** `booking.BookingService` uses `payments.internal.PaymentGateway`.
   ```
   ModuleRulesTest: Tests run: 4, Failures: 0
   ModuleBoundaryTest.internal_packages_are_module_private <<< FAILURE!
   Rule 'classes that reside in a package 'com.ticketing.*.internal..' should be used only
   from their own module' was violated (3 times):
   Constructor <BookingService.<init>()> calls constructor <PaymentGateway.<init>()> (BookingService.java:6)
   Field <BookingService.gateway> has type <PaymentGateway> (BookingService.java:0)
   Method <BookingService.book()> calls method <PaymentGateway.charge()> (BookingService.java:9)
   Tests run: 6, Failures: 1 -> BUILD FAILURE (surefire)
   ```
   It compiled, because `PaymentGateway` is `public`, so Java can't stop it (Q19). Only
   `ModuleBoundaryTest` failed, because it scans the real `com.ticketing` code;
   `ModuleRulesTest` only scans fixtures. One bad import gave 3 violations, one per kind of
   dependency (constructor call, field type, method call). The field shows line 0 because
   bytecode stores no line number for a field declaration.
2. Pin `org.slf4j:slf4j-api:1.7.36` in the app POM → dependency convergence error.
   **Done 2026-12-01 (learner):**
   ```
   Rule 2: ...DependencyConvergence failed with message:
   Dependency convergence error for org.slf4j:slf4j-api:jar:2.0.20. Paths to dependency are:
   +-ticketing-app +-spring-boot-starter:4.2.0 +-spring-boot-starter-logging:4.2.0
       +-logback-classic:1.6.6     +-slf4j-api:2.0.20
       +-log4j-to-slf4j:2.26.1     +-slf4j-api:2.0.20
       +-jul-to-slf4j:2.0.20       +-slf4j-api:2.0.20
   and
   +-ticketing-app +-org.slf4j:slf4j-api:jar:1.7.36
   ```
   Three paths want 2.0.20, our direct line wants 1.7.36. Nearest-wins would have picked
   1.7.36, giving a NOP logger with Logback 1.6.6 (notes Q24).
3. Run Maven with `JAVA_HOME` pointing at JDK 17 → `requireJavaVersion` failure.
   **Done 2026-12-01 (learner):**
   ```
   Rule 0: RequireMavenVersion passed
   ...
   Rule 1: org.apache.maven.enforcer.rules.version.RequireJavaVersion failed with message:
   Maven must run on JDK 21+. Point JAVA_HOME at a JDK 21.
   ticketing-parent ... FAILURE | shared ... SKIPPED | ticketing-app ... SKIPPED
   ```
   It failed on the very first module, before the toolchain or any compiling. Without this
   rule, the toolchain would still compile on 21, but plugins that run inside Maven's own
   JVM (Checkstyle 14 needs Java 21) would crash later with `UnsupportedClassVersionError`
   (notes Q25).
4. Break the formatting of `TicketingApplication` → Spotless failure.
   **Done 2026-12-01 (learner):** extra indentation on the `SpringApplication.run` line.
   ```
   Tests run: 6, Failures: 0 ... Building jar ... ticketing-app-0.1.0-SNAPSHOT.jar
   --- spotless:3.12.0:check @ ticketing-app ---
   Spotless.Java is keeping 12 files clean - 1 needs changes to be clean
   The following files had format violations:
       src\main\java\com\ticketing\TicketingApplication.java
   -············SpringApplication.run(TicketingApplication.class,·args);
   +····SpringApplication.run(TicketingApplication.class,·args);
   Run 'mvn spotless:apply' to fix these violations.
   ticketing-parent SUCCESS | shared SUCCESS | ticketing-app FAILURE
   ```
   The code compiled and the tests passed: formatting isn't a compile error, so only the
   gate catches it. Spotless runs in `verify`, after the tests and the jar. The `-` line is
   your file and the `+` line is what google-java-format wants; `·` marks a space.

## 6. Trade-offs

- **Spring Boot starter parent vs importing the BOM:** the starter parent gives plugin
  defaults for free but takes our only `<parent>` slot. Importing the BOM keeps the slot free
  (useful with a corporate parent) at the cost of configuring compiler, Surefire and
  repackaging ourselves.
- **`libs/shared` as a module from day one:** extra POM now, but Phase 4 services reuse it,
  and the compiler stops `shared` from depending on app code.
- **ArchUnit vs separate Maven modules per feature vs JPMS:** ArchUnit keeps one deployable
  and fast builds, but catches violations at test time, not compile time.
- **Strict gates early:** slower first commits; gates added late meet hundreds of violations
  and get switched off.
- **What ArchUnit can't see:** two modules sharing a database table, reflection, HTTP calls.

## 7. Interview Line

**30 seconds:** "One parent POM owns every version through dependencyManagement, on top of
Spring Boot's tested BOM, so modules can't drift. The Maven wrapper pins Maven with a checksum
and the build enforces JDK 21. Every build runs formatting, Checkstyle, dependency convergence
and ArchUnit module-boundary tests, and a gitleaks hook blocks secrets before they're
committed."

**3 minutes:** add (1) dependencyManagement vs dependencies, and why the parent's
`<dependencies>` stays empty; (2) the reactor builds in dependency order, and cycles fail;
(3) why Java visibility can't protect module internals, so the rule is a test, and how we
test that test with fixtures; (4) the wrapper-checksum bug as a story about verifying that
security controls actually fire; (5) what ArchUnit can't see (database coupling) and how
facades and events handle that later.