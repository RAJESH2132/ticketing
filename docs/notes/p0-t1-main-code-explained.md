# P0-T1 Main Code Explained: what we built outside the tests

These notes cover everything in P0-T1 **except the tests** (those are in
`p0-t1-testing-explained.md`): the Java code in `src/main`, the build files, and the repo setup.

Legend: **[MUST]** = know it and say it in an interview · **[UNDERSTAND]** = explain it if
asked · **[PLUMBING]** = know it exists; don't memorize it.

---

## 1. The honest picture first [MUST]

P0-T1 is the **skeleton** task. There is almost no business code yet, and that's on purpose.

| Kind of code | Files | How much |
| --- | --- | --- |
| **Java in `src/main`** | `TicketingApplication.java` | 1 class, 11 lines |
| **Build code** (Maven POMs) | root `pom.xml`, `libs/shared/pom.xml`, `apps/ticketing-app/pom.xml` | Most of the work |
| **Build tooling** | `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties` | Pinned Maven |
| **Quality config** | `config/checkstyle/checkstyle.xml` | Style rules |
| **Repo hygiene** | `.gitignore`, `.gitattributes`, `.githooks/pre-commit` | Git safety |

**Why build the skeleton first?** Every later feature (events, booking, payments) lands in
this structure and passes through these gates. Gates added on day one cost nothing. Gates added
in month six meet hundreds of violations, and people switch them off.

> Interview line: "I start with the build and the quality gates before any feature, so every
> line of business code is born formatted, checked and boundary-tested."

---

## 2. The project layout [MUST]

```
ticketing/
├── pom.xml                          PARENT: versions, module list, quality gates
├── mvnw, mvnw.cmd, .mvn/wrapper/    Maven wrapper (Maven 3.9.16 + SHA-256)
├── config/checkstyle/checkstyle.xml
├── .githooks/pre-commit             gitleaks secret scan
├── libs/
│   └── shared/                      LIBRARY: code reused by apps (empty for now)
│       └── pom.xml
└── apps/
    └── ticketing-app/               APPLICATION: the runnable Spring Boot app
        ├── pom.xml
        └── src/
            ├── main/java/com/ticketing/TicketingApplication.java
            └── test/java/com/ticketing/architecture/...   (see testing notes)
```

- **`libs/` vs `apps/`:** a lib is used by others and never runs on its own. An app has a
  `main` method and gets deployed. (Notes Q1)
- **`src/main` vs `src/test`:** the Maven standard layout. Only `src/main` goes into the
  production jar. (Notes Q2)
- **Dependency direction:** `ticketing-app` → `shared`, never the other way. The compiler
  enforces this, because `shared` has no dependency on the app.

---

## 3. `TicketingApplication.java`: the only main class [MUST]

```java
package com.ticketing;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class TicketingApplication {
  public static void main(String[] args) {
    SpringApplication.run(TicketingApplication.class, args);
  }
}
```

### Line by line

| Line | What it does |
| --- | --- |
| `package com.ticketing;` | Puts the class in the **root package**. This is important; see below. |
| `@SpringBootApplication` | One annotation that combines **three**: `@Configuration`, `@EnableAutoConfiguration` and `@ComponentScan`. |
| `public static void main(...)` | The normal Java entry point: `java -jar` starts here. |
| `SpringApplication.run(...)` | Starts Spring: creates the container, scans for beans, auto-configures, then runs. |

### What the three hidden annotations do [MUST]

| Annotation | Meaning |
| --- | --- |
| `@Configuration` | This class can define beans (objects Spring creates and manages). |
| `@EnableAutoConfiguration` | Spring Boot looks at the jars on the classpath and configures matching things. For example, if a database driver is present, it creates a `DataSource`. |
| `@ComponentScan` | Find classes marked `@Component`, `@Service`, `@Repository` or `@Controller` **in this package and every sub-package**, and turn them into beans. |

### Why it lives in `com.ticketing` (the root) [MUST]

`@ComponentScan` scans **downwards** from the main class's package. Because the main class is
in `com.ticketing`, Spring finds every future module:

```
com.ticketing                    ← TicketingApplication (scan starts here)
com.ticketing.booking            ← found ✔
com.ticketing.payments.internal  ← found ✔
```

If it lived in `com.ticketing.app`, Spring would **not** find `com.ticketing.booking`.
The beans would be missing and the app would fail at startup with
`NoSuchBeanDefinitionException`. (Notes Q17)

### What happens if you run it today? [UNDERSTAND]

We only have `spring-boot-starter` (core Spring, no web server). So the app would start the
container, find nothing to do, and **exit**. That's expected. A web server
(`spring-boot-starter-web`) arrives with the first REST endpoint in a later task.

---

## 4. The root `pom.xml`: the heart of the build [MUST]

The root POM has **two jobs**:
1. **Aggregator:** `<modules>` lists the modules, so one command builds them all.
2. **Parent:** the children inherit its versions and plugin settings through `<parent>`.

### 4.1 Its own parent: Spring Boot

```xml
<parent>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-parent</artifactId>
  <version>4.2.0</version>
  <relativePath/>      <!-- empty = don't look on disk, download it from Maven Central -->
</parent>
```

This gives us two things for free:
- **A BOM (bill of materials):** tested, compatible versions of hundreds of libraries (Jackson,
  Logback, JUnit, AssertJ...). That's why the app POM has **no version numbers**. (Notes Q16)
- **Plugin defaults:** the compiler set to `java.version`, Surefire for tests, and so on.

The chain is: **Spring Boot parent → our parent → our modules.**

### 4.2 Coordinates [MUST]

```xml
<groupId>com.ticketing</groupId>          <!-- who: organisation, reversed domain -->
<artifactId>ticketing-parent</artifactId> <!-- what: this project's name -->
<version>0.1.0-SNAPSHOT</version>         <!-- which: SNAPSHOT = still in development -->
<packaging>pom</packaging>                <!-- produces no jar; only holds config -->
```

- **Coordinates** = `groupId:artifactId:version`, the unique "address" of any Maven artifact.
  (Notes Q4)
- **`0.1.0`** follows semver: before 1.0, nothing is promised to be stable. **`SNAPSHOT`** means
  "may change at any time"; a release version never changes once published. (Notes Q12)
- **`packaging pom`**: parents and aggregators produce no code, so no jar. (Notes Q7)

### 4.3 Modules [MUST]

```xml
<modules>
  <module>libs/shared</module>
  <module>apps/ticketing-app</module>
</modules>
```

These are **folder paths**, not names. Maven builds them in **dependency order**, not list
order. You proved it: with the app listed first, the order was still parent → shared → app.
(Notes Q9)

### 4.4 Properties

```xml
<java.version>21</java.version>             <!-- read by Spring Boot's compiler settings -->
<archunit.version>1.5.1</archunit.version>  <!-- not in Spring's BOM, so we pin it -->
<maven-enforcer-plugin.version>3.7.0</...>  <!-- every plugin version pinned here -->
```

All versions live in **one place**. To upgrade, you change one line.

### 4.5 `dependencyManagement` vs `dependencies` [MUST: the classic interview question]

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>com.ticketing</groupId>
      <artifactId>shared</artifactId>
      <version>${project.version}</version>   <!-- always the same version as us -->
    </dependency>
    <dependency> ...archunit-junit5 ${archunit.version}... </dependency>
  </dependencies>
</dependencyManagement>

<!-- Deliberately no <dependencies> here -->
```

| | `dependencyManagement` | `dependencies` |
| --- | --- | --- |
| What it does | A **version table**. It says "if anyone uses X, use version Y." | **Adds** the jar to the classpath |
| Adds a jar? | **No** | **Yes** |
| In the parent | Inherited as rules | Inherited by **every** child, wanted or not |

So the parent has a full version table but **an empty `<dependencies>` section**. Each module
declares only what it actually uses, without a version.

> Interview line: "dependencyManagement pins versions without adding anything; a module opts
> in by declaring the dependency without a version. I keep the parent's dependencies empty so
> nothing leaks into modules that don't need it."

### 4.6 `pluginManagement` vs `plugins` [UNDERSTAND]

It's the same idea as dependencies:
- `pluginManagement` = **plugin versions and settings**; nothing runs from it.
- `plugins` = **actually run** these plugins in this build and in every child.

### 4.7 The quality gates (the `<plugins>` section) [MUST: know what each one catches]

| Plugin | Phase it runs in | Catches | Drill that proved it |
| --- | --- | --- | --- |
| **Enforcer** `requireMavenVersion [3.9,)` | validate (first) | Maven too old | n/a |
| **Enforcer** `requireJavaVersion [21,)` | validate | Maven running on JDK 17 | Drill 3 ✔ |
| **Enforcer** `dependencyConvergence` | validate | Two versions of one jar | Drill 2 ✔ |
| **Enforcer** `banDuplicatePomDependencyVersions` | validate | The same dependency listed twice in a POM | n/a |
| **Toolchains** `[21,22)` | validate | Compile or test on a JDK other than 21 | n/a |
| **JaCoCo** `prepare-agent` + `report` | before tests / verify | Measures coverage (report only for now) | n/a |
| **Spotless** (google-java-format) | verify | Unformatted code | Drill 4 ✔ |
| **Checkstyle** | verify | Star imports, empty catch, TODO, magic numbers, bad names | n/a |

**Two JDK guards, two different JVMs** [UNDERSTAND] (Notes Q25):
- **Maven's own JVM** (from `JAVA_HOME`) runs the plugins: Checkstyle 14 needs Java 21. The
  **Enforcer** guards it.
- The **toolchain JDK** runs `javac` and the tests. The **Toolchains plugin** guards it.

**Version drift, the reason for `dependencyConvergence`** [MUST] (Notes Q24):
Maven's default is **nearest wins**: the version closest to your POM wins, even if it is
older. In Drill 2, a direct `slf4j-api 1.7.36` would have beaten the `2.0.20` that Logback
needs, so logging would have **silently stopped** (NOP logger). Convergence turns that silent
bug into a loud build failure.

---

## 5. `libs/shared/pom.xml` [UNDERSTAND]

```xml
<parent>
  <groupId>com.ticketing</groupId>
  <artifactId>ticketing-parent</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <relativePath>../../pom.xml</relativePath>   <!-- two folders up: libs/shared → root -->
</parent>
<artifactId>shared</artifactId>
```

- `groupId` and `version` are **inherited**, so only `artifactId` is written.
- `relativePath ../../pom.xml`: the default is `../pom.xml` (one level up). Our modules sit
  **two** levels deep, so we have to say so. (Notes Q10)
- It's empty for now (hence the build warning `JAR will be empty`). Shared value types such
  as `Money` or IDs arrive in later tasks.

---

## 6. `apps/ticketing-app/pom.xml` [MUST]

```xml
<dependencies>
  <dependency> com.ticketing : shared </dependency>                     <!-- our lib -->
  <dependency> spring-boot-starter </dependency>                         <!-- Spring core -->
  <dependency> spring-boot-starter-test  <scope>test</scope> </dependency>
  <dependency> archunit-junit5           <scope>test</scope> </dependency>
</dependencies>
```

- **No `<version>` anywhere.** Versions come from our parent (`shared`, ArchUnit) or from the
  Spring Boot BOM (starters). (Notes Q13)
- **`<scope>test</scope>`**: available to `src/test` only, and never packaged for production.
  (Notes Q18)
- `spring-boot-starter-test` bundles JUnit 5, AssertJ, Mockito and Spring's test tools.

---

## 7. The Maven wrapper [MUST]

```
mvnw / mvnw.cmd                          scripts you run instead of "mvn"
.mvn/wrapper/maven-wrapper.properties    which Maven to download + its SHA-256
```

```properties
distributionUrl=https://repo.maven.apache.org/.../apache-maven-3.9.16-bin.zip
distributionSha256Sum=5af3b743...
```

- **Why:** everyone, including CI, builds with **exactly** Maven 3.9.16 without installing
  it. No more "works on my machine".
- **SHA-256:** if the downloaded zip has been tampered with, the hash won't match and the
  wrapper refuses to run it. This is **supply-chain protection**. (Notes Q13)
- **The bug we found (great interview story)** (Notes Q14): the properties file had **no
  final newline**. The shell script's `read` loop silently skipped the last line, which was the
  checksum line. So the check was **switched off, with no error**. We found it by testing that
  the control actually fires.

> Interview line: "A security check you haven't seen fail is a check you don't have. Our
> wrapper checksum was silently skipped because of a missing newline. I only found it by
> testing the control itself."

---

## 8. Repo hygiene files [UNDERSTAND]

### `.gitignore`
```
target/              build output, always regenerated
.idea/ .vscode/ ...  personal IDE files
.env  .env.*         local secrets...
!.env.example        ...except the template with no real values
```

### `.gitattributes`
```
* text=auto eol=lf   store all text files with LF line endings
*.cmd text eol=crlf  Windows scripts need CRLF
mvnw  text eol=lf    the shell script breaks with CRLF
*.jar binary         never touch binary files
```
**Why:** Windows uses CRLF and Linux/CI uses LF. Without this, Spotless would report
"formatting changes" on every file in CI, and `mvnw` would fail on Linux.

### `.githooks/pre-commit`
```sh
if ! command -v gitleaks ...; then exit 1; fi        # no gitleaks → no commit
exec gitleaks git --pre-commit --staged --redact ... # scan only what you're committing
```
- Activated per clone with `git config core.hooksPath .githooks`.
- **Tested:** a fake GitHub token was blocked (exit 1, shown as REDACTED); clean staging
  passed (exit 0).
- **If a secret ever leaks:** rotate it **first**, then clean history. Once it's pushed, assume
  it was copied.

### `config/checkstyle/checkstyle.xml`
Rules a formatter can't fix: `AvoidStarImport`, `UnusedImports`, `EmptyCatchBlock`,
`EqualsHashCode`, `MissingSwitchDefault`, `TodoComment`, `MagicNumber`, naming rules.
**Spotless = how the code looks. Checkstyle = risky patterns and names.**

---

## 9. What `./mvnw verify` actually does, in order [UNDERSTAND]

For **each** module, in reactor order (parent → shared → app):

```
1. enforcer        Maven version, JDK, convergence         (fail fast)
2. toolchains      pick JDK 21
3. jacoco          attach the coverage agent
4. compile         src/main  → target/classes
5. testCompile     src/test  → target/test-classes
6. surefire        run tests  (Tests run: 6)
7. jar             package target/classes
8. spotless:check  formatting
9. checkstyle      style
10. jacoco:report  coverage report
```

If any step fails, that module shows **FAILURE** and the modules after it show **SKIPPED**.
You saw both in the drills.

---

## 10. Gaps found while writing these notes [MUST READ]

I checked these notes against the real files, and found two things that aren't done yet:

1. **Not a fat jar yet. FIXED 2026-12-01 (learner).** Earlier notes (Q5, Q18) described
   `ticketing-app.jar` as a runnable fat jar, but the `spring-boot-maven-plugin` wasn't
   declared in the **app** POM. The Spring Boot parent only *configures* it in
   `pluginManagement`; it runs only once a module lists it in `<plugins>`. The learner added it
   (no version, no executions, app POM only, so `shared` stays a plain library jar). Evidence:
   ```
   --- jar:3.5.1:jar ---              Building jar: ...ticketing-app-0.1.0-SNAPSHOT.jar
   --- spring-boot:4.2.0:repackage --- Replacing main artifact ... with repackaged archive,
                                       adding nested dependencies in BOOT-INF/.
                                       original renamed to ...jar.original
   jar tf ... →  org/springframework/boot/loader/launch/JarLauncher.class
                 BOOT-INF/classes/com/ticketing/TicketingApplication.class
                 BOOT-INF/lib/shared-0.1.0-SNAPSHOT.jar
   java -jar ... → Spring Boot banner (v4.2.0) ... Started TicketingApplication in 1.598 seconds
                   (then the process exits: no web server, so nothing keeps it alive)
   ```
   How `java -jar` works: the manifest's `Main-Class` is Spring's **`JarLauncher`**, not our
   class. JarLauncher builds a classpath from `BOOT-INF/classes` and the jars nested in
   `BOOT-INF/lib`, then calls our `TicketingApplication.main` (named in `Start-Class`).
   Plain Java can't load jars nested inside a jar, which is why the launcher exists.
2. **ADR-001 is missing.** The root POM says plugin versions are "recorded in ADR-001", but
   `docs/adr/` doesn't exist yet. The project rules require ADRs for decisions (Kafka KRaft,
   mock OIDC, JDK 21, pinned tool versions).

---

## 11. Summary: what to remember

1. P0-T1 = **skeleton + quality gates**. Only 1 Java class, by design.
2. The main class sits in the **root package**, so `@ComponentScan` finds every module.
3. `@SpringBootApplication` = `@Configuration` + `@EnableAutoConfiguration` + `@ComponentScan`.
4. Parent POM = **aggregator** (`<modules>`) + **inheritance** (`<parent>`).
5. **`dependencyManagement` pins versions and adds nothing.** Children declare dependencies
   without a version. The parent's `<dependencies>` stays empty.
6. The Spring Boot parent gives us a **BOM** of tested versions plus plugin defaults.
7. Reactor order = **dependency order**, not list order.
8. Gates: Enforcer (Maven, JDK, drift), Toolchains (JDK 21), Spotless (format), Checkstyle
   (style), JaCoCo (coverage), gitleaks (secrets). **Fail fast, with a clear message.**
9. Wrapper + SHA-256 = the same Maven everywhere and protection against tampering. Test that
   your security controls actually fire.

### 30-second interview answer

"It's a Maven multi-module build: a parent POM on top of Spring Boot's BOM owns every version
through dependencyManagement, so modules can't drift. There's a shared library and the app
module, built in dependency order. The Maven wrapper pins Maven with a checksum. Every
`verify` enforces JDK 21 and dependency convergence, checks formatting and Checkstyle, and
runs ArchUnit boundary tests. A gitleaks pre-commit hook blocks secrets. The main class sits
in the root package so component scanning covers every module."

---

## 12. Self-check (answer out loud)

1. What three annotations does `@SpringBootApplication` combine?
2. What breaks if the main class moves to `com.ticketing.app`?
3. Difference between `dependencyManagement` and `dependencies`?
4. Why is the parent's `<dependencies>` section empty?
5. Why does the app POM have no version numbers?
6. How does Maven decide the build order?
7. Why are there two JDK checks (Enforcer and Toolchains)?
8. What does `dependencyConvergence` protect against, and what does "nearest wins" mean?
9. Why does the wrapper store a SHA-256, and how was that check silently off?
10. Why do we need `.gitattributes` on a Windows machine?

<details><summary>Answers</summary>

1. `@Configuration`, `@EnableAutoConfiguration`, `@ComponentScan`.
2. Component scan starts at `com.ticketing.app`, so `com.ticketing.booking` and the other
   modules aren't found. Startup fails with missing beans.
3. `dependencyManagement` only sets versions; `dependencies` actually adds the jar.
4. Everything in it is inherited by every child, so jars would leak into modules that don't
   need them.
5. Versions come from our parent's `dependencyManagement` and from the Spring Boot BOM.
6. From the dependencies between modules (a topological sort); the `<modules>` order is only
   a tie-breaker.
7. Plugins run in Maven's own JVM (the Enforcer guards it); compiling and tests use the
   toolchain JDK (the Toolchains plugin guards it).
8. Two different versions of one library. Nearest wins = the version declared closest to your
   POM is picked, even if it's older, which can silently break things (the SLF4J NOP logger).
9. To detect a tampered download. The properties file had no final newline, so the shell
   `read` loop skipped the checksum line.
10. Windows uses CRLF, and CI and `mvnw` need LF. Without it, Spotless diffs appear everywhere
    and the script breaks on Linux.

</details>
