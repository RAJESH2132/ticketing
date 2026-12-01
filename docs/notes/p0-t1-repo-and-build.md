# P0-T1 Notes: Repo and Build

Questions asked while building P0-T1, with answers. Reread these before interviews.

---

## Q1. Why is `shared` under `libs/` and `ticketing-app` under `apps/`? What's the difference between a library and an app?

**Short answer:** an **app** is something you *run*; a **library** is something other code *uses*.

| | App (`apps/ticketing-app`) | Library (`libs/shared`) |
| --- | --- | --- |
| Has a `main` method / starts a server | Yes | No |
| Output | An executable "fat jar" (`java -jar ticketing-app.jar`) with all its dependencies inside | A plain jar with only its own classes |
| Who uses it | Users, through HTTP | Other modules, as a Maven dependency |
| Depends on | Libraries | Nothing in `apps/` (never the other way) |

**Why separate folders:**
- The folder name tells you the role at a glance. In Phase 4 we add more apps
  (`gateway`, `booking-service`, `payment-service` and so on), and all of them reuse `libs/shared`.
- Dependencies point one way: **apps → libs, never libs → apps**. If `shared` imported
  code from `ticketing-app`, every future service would drag in the whole monolith.
- `shared` holds only things every module needs (error model, `Money`, ids). If something is
  used by one module only, it does not belong in `shared`.

**Interview line:** "Apps are deployable and runnable; libs are reusable building blocks.
Dependencies flow from apps to libs only, which keeps libs small and lets us split the
monolith into services later without copying code."

---

## Q2. Why do `src/main/java` and `src/test/java` sit side by side? Which one ends up in the final jar?

**Short answer:** this is Maven's standard layout. **Only `src/main` goes into the jar.**
`src/test` is compiled and run during the build, then left out.

```
src/
  main/java/        production code    → compiled to target/classes      → in the jar
  main/resources/   config files        → copied to target/classes        → in the jar
  test/java/        tests               → compiled to target/test-classes → NOT in the jar
  test/resources/   test config/data    → copied to target/test-classes   → NOT in the jar
```

**Why side by side:**
- **Convention over configuration:** every Maven tool, IDE and CI knows this layout,
  so nothing needs configuring.
- **Same package names:** a test in `src/test/java/com/ticketing/booking/` is in the same
  package as the code it tests, so it can test package-private classes.
- **Separate classpaths:** test-only libraries (JUnit, Mockito, ArchUnit, Testcontainers)
  use `<scope>test</scope>`. They're available to `src/test` but never shipped to production.

**Why it matters:** production stays small and safe. Test libraries and test data never reach
the server, so there's less to download, less to start and fewer libraries that could have
security holes.

**Interview line:** "Maven keeps production and test code in parallel trees with the same
packages. Tests can reach package-private code, test dependencies are test-scoped, and
only `src/main` is packaged, so nothing test-related ships."

---

## Q3. Why `src/main/java/com/ticketing/...`? Is this a standard?

**Short answer:** yes. Two standards stack on top of each other:

1. **Maven Standard Directory Layout** gives `src/main/java` and `src/test/java`.
   Every Maven, Gradle and IDE project in the world uses it.
2. **Java package rules** give `com/ticketing/...`. In Java, the **folder path must match the
   package name**. A class declared `package com.ticketing.shared;` must live in
   `.../com/ticketing/shared/`, or the compiler rejects it.

```
apps/ticketing-app/src/main/java/com/ticketing/TicketingApplication.java
└──── module ────┘└─ Maven ──┘└─ package ─┘
                               package com.ticketing;
```

**Why `com.ticketing`:** the convention is a **reversed domain name** (`google.com` gives
`com.google`). It makes package names globally unique, so our `com.ticketing.shared.Money`
can never clash with another library's `Money` class. (Strictly, you should own the domain.
For a learning project, `com.ticketing` is fine.)

**Why `shared` gets its own sub-package (`com.ticketing.shared`):** the spec's rule (SPEC 0.6)
is **package-by-module**: `com.ticketing.<module>`. Every module gets one top-level package:

```
com.ticketing                  → app entry point (TicketingApplication)
com.ticketing.shared           → shared library
com.ticketing.catalog          → Phase 1 module (public API)
com.ticketing.catalog.internal → its hidden implementation
com.ticketing.booking          → Phase 1 module
```

This is what lets an ArchUnit test say "nobody outside `booking` may touch
`com.ticketing.booking.internal`". The package name *is* the module boundary.

**Why the test tree mirrors the same packages:** a test in `src/test/java/com/ticketing/booking/`
is in package `com.ticketing.booking`, so it can test package-private classes without
making them public just for tests.

**Interview line:** "Maven's standard layout separates main and test sources; inside them, Java
requires folders to match packages. We use a reversed-domain root and one package per module,
so the package name itself defines the module boundary we enforce with ArchUnit."

---

## Q4. What are Maven coordinates (`groupId`, `artifactId`, `version`)?

**Short answer:** coordinates are the **unique address of a jar** in the Maven world.
Like a postal address (country, street, house number), the three together point to exactly
one file.

| Part | Means | Analogy | Example |
| --- | --- | --- | --- |
| `groupId` | Who owns it: the organisation or project. Reversed domain, like packages. | Company | `com.ticketing`, `org.springframework.boot` |
| `artifactId` | Which module or jar within that group | Product | `shared`, `spring-boot-starter` |
| `version` | Which release of it | Edition | `0.1.0-SNAPSHOT`, `4.2.0` |

Written in short form as `groupId:artifactId:version`, for example
`org.springframework.boot:spring-boot-starter:4.2.0`.

**Our project:**

| Module | groupId | artifactId | version | packaging |
| --- | --- | --- | --- | --- |
| Parent | `com.ticketing` | `ticketing-parent` | `0.1.0-SNAPSHOT` | `pom` |
| Shared lib | (inherited) | `shared` | (inherited) | `jar` (default) |
| App | (inherited) | `ticketing-app` | (inherited) | `jar` (default) |

- Children **inherit `groupId` and `version`** from the parent, so they only write their own
  `artifactId`. One place to bump the version for all modules.
- `packaging pom` means the parent produces **no jar**: it only holds shared configuration
  and the list of modules.

**Where the address is used:**
1. **Declaring a dependency.** `ticketing-app` says "I need `com.ticketing:shared`", using the
   same coordinates.
2. **The local repository.** After `mvnw install`, the jar is stored at a path built from them:
   `~/.m2/repository/com/ticketing/shared/0.1.0-SNAPSHOT/shared-0.1.0-SNAPSHOT.jar`
   (`groupId` dots become folders, then `artifactId`, then `version`).
3. **Maven Central.** Downloads use the same path scheme:
   `repo1.maven.org/maven2/org/springframework/boot/spring-boot-starter/4.2.0/...`

**SNAPSHOT vs release:**
- `0.1.0-SNAPSHOT` = "work in progress, may change". Maven re-checks it for newer builds.
- `0.1.0` = a release. **Immutable**: once published, the same coordinates must always mean
  the same bytes. That's why builds that use only release versions are reproducible.

**Version numbers (semantic versioning), `MAJOR.MINOR.PATCH`:**
- PATCH (4.2.**1**): bug fixes, safe to upgrade.
- MINOR (4.**3**.0): new features, backward compatible.
- MAJOR (**5**.0.0): breaking changes; read the migration guide.

**Interview line:** "Every Maven artifact is identified by groupId, artifactId and version.
Children inherit group and version from the parent. Released versions are immutable, which
makes builds reproducible; SNAPSHOTs are for work in progress."

---

## Q5. Why are there three `pom.xml` files?

**Short answer:** in Maven, **one `pom.xml` = one module = one output**. We have two modules
that each produce a jar, plus one parent that ties them together.

```
pom.xml                      → parent: produces nothing, owns shared settings
libs/shared/pom.xml          → builds shared.jar
apps/ticketing-app/pom.xml   → builds ticketing-app.jar (runnable)
```

**What each one says:**

| File | Says |
| --- | --- |
| Root `pom.xml` | "These are my modules. Here are the versions and plugins everyone uses." |
| `libs/shared/pom.xml` | "I'm `shared`. My parent is the root. I need these dependencies." |
| `apps/ticketing-app/pom.xml` | "I'm `ticketing-app`. My parent is the root. I need `shared` + Spring Boot." |

**The root POM has two separate jobs:**

1. **Aggregator** (`<modules>`): "build these modules together, in the right order".
   Running `./mvnw verify` in the root builds all modules in one go. Maven works out the
   order from dependencies: `shared` first, because `ticketing-app` depends on it.
   This combined build is called the **reactor**.
2. **Parent** (`<parent>` in the children): children **inherit** its `groupId`,
   `version`, `dependencyManagement`, `pluginManagement` and plugins. That's why child
   POMs stay short.

**Why not just one `pom.xml` for everything?**
- One POM = one jar. You couldn't build `shared` as a separate library for the Phase 4
  services to reuse.
- Each module gets **its own classpath**. `shared` doesn't see Spring Boot unless it
  declares it. That's a compile-time guard: if `shared` accidentally imports app code,
  it simply doesn't compile.
- In Phase 4 we add 5 more apps; each is just one more short `pom.xml` and one more line
  in `<modules>`.

**Why not completely separate projects (separate repos)?**
- Every change to `shared` would need a release and a version bump in every app.
  A multi-module build changes and tests everything together in one commit.

**Interview line:** "Each Maven module has its own POM and produces one artifact. The root
POM is both the aggregator, building all modules in dependency order as a reactor, and the
parent, so children inherit versions and plugins. That gives us separate jars and classpaths
with one build and one place to manage versions."

---

## Q6. One parent, so do we get one jar to run, or several?

**Short answer:** the build makes **two jars**, but you **run only one**:
`ticketing-app.jar`. A single parent doesn't mean a single jar. The parent produces nothing
(`packaging pom`); each child produces its own jar.

```
./mvnw package produces:
  libs/shared/target/shared-0.1.0-SNAPSHOT.jar                 ← library, not runnable
  apps/ticketing-app/target/ticketing-app-0.1.0-SNAPSHOT.jar   ← runnable "fat jar"
```

**How `shared` reaches production:** the Spring Boot Maven plugin repackages
`ticketing-app.jar` as a **fat jar** (also called an "uber jar"). It contains the app's
own classes **plus every dependency jar**, including `shared.jar`:

```
ticketing-app-0.1.0-SNAPSHOT.jar
  BOOT-INF/classes/           ← TicketingApplication and the app's own code
  BOOT-INF/lib/
      shared-0.1.0-SNAPSHOT.jar
      spring-boot-4.2.0.jar
      ... every other dependency
  META-INF/MANIFEST.MF        ← says which main class to start
```

So production needs just one file and one command:

```
java -jar apps/ticketing-app/target/ticketing-app-0.1.0-SNAPSHOT.jar
```

**Phases 1-3 (modular monolith):** one runnable jar. All modules (catalog, booking,
payment and so on) are **packages inside** `ticketing-app`, not separate jars. That's the point
of a modular monolith: one deployable unit, with clear internal boundaries.

**Phase 4 (microservices):** several apps, so **several runnable jars**, each started
separately (each in its own Docker container):

```
gateway.jar  catalog-service.jar  booking-service.jar  payment-service.jar  notification-service.jar
```

Each one bundles **its own copy** of `shared.jar` inside its fat jar. They still share one
parent POM, so they all build with the same versions.

**Key idea:** the parent POM shares *build configuration*; it says nothing about how many
things you deploy. **Number of runnable jars = number of modules under `apps/`.**

**Interview line:** "The parent only shares configuration. Each app module is repackaged by
Spring Boot into a fat jar containing its libraries, including our shared lib. In the
monolith phase that's one deployable; when we split into services, each service is its own
fat jar, still built from the same parent."

---

## Q7. If only the app jar is run, and it already contains `shared.jar`, what is `shared.jar` for?

**Short answer:** `shared.jar` is an **ingredient**, not a dish. You never serve it on
its own, but the dish can't be made without it. The copy inside the fat jar *is*
`shared.jar`; the build makes it first so the app can include it.

```
1. build shared      → shared.jar            (compiled and tested on its own)
2. build app         → compiles against shared.jar
3. repackage app     → copies shared.jar into BOOT-INF/lib/ of the fat jar
```

**Why keep it as a separate module, instead of just a package inside the app?**

1. **Reuse across apps (the main reason, Phase 4).** Five services will need the same
   error model, `Money` and id types. With one `shared` module, they all include the same
   tested jar. Without it, you copy-paste the code five times, and the copies drift apart.
   For example, one service rounds money differently, and the totals stop matching.
2. **A boundary the compiler enforces.** `shared` has its own classpath containing only what
   it declares. If someone writes `import com.ticketing.booking...` in `shared`, it
   **doesn't compile**, because booking isn't on its classpath. A package inside the app
   can't give that guarantee; only a test (ArchUnit) or code review could catch it.
3. **Small and stable by design.** A separate module makes people think twice before adding
   to it. Only code that *every* module needs belongs there.
4. **Built and tested once.** `shared`'s own tests run in its own module; the apps reuse the
   result.

**Honest trade-off:** in Phases 1-3 there is only one app, so `shared` *could* be a package
inside it. We make it a module from day one because (a) Phase 4 needs it, and moving code
later is painful, and (b) the compile-time boundary is free protection from the start.

**Interview line:** "The shared module is a build-time building block. It's never deployed
alone; Spring Boot packs it into each app's fat jar. Keeping it as its own module gives us
one tested copy reused by every service, and a compiler-enforced rule that the shared kernel
never depends on feature code."

---

## Q8. What are `modelVersion` and `packaging`?

### `modelVersion`

**Short answer:** the version of the **POM file format** itself, not of our project.
It tells Maven "read this file using the rules of POM format 4.0.0".

- It is **always `4.0.0`** for Maven 2 and 3, and has been since 2005.
- Maven 4 adds an optional `4.1.0` format, but `4.0.0` still works everywhere.
- Treat it as fixed boilerplate. If it's missing or wrong, Maven refuses to read the file.

**Don't mix it up with `version`:**

| Tag | Version of what | Our value | Changes? |
| --- | --- | --- | --- |
| `modelVersion` | The POM **file format** | `4.0.0` | Never (for us) |
| `version` | **Our project** | `0.1.0-SNAPSHOT` | With every release |

### `packaging`

**Short answer:** **what this module produces.** It also decides which build steps Maven
runs by default.

| Packaging | Produces | Default build steps | Used for |
| --- | --- | --- | --- |
| `jar` (the default if omitted) | A `.jar` file | compile, test, build the jar | Libraries and Spring Boot apps (`shared`, `ticketing-app`) |
| `pom` | **Nothing** (just the POM) | no compile, no jar | Parents and aggregators (our root `pom.xml`) |
| `war` | A `.war` file | compile, test, build the war | Old-style apps deployed into Tomcat/WildFly (we don't use this) |

**Why the root must say `pom`:**
- A parent that lists `<modules>` **must** have `packaging pom`, or Maven fails with
  *"Aggregator projects require 'pom' as packaging."*
- Without it, Maven assumes `jar` and tries to compile and package a jar from a folder that
  has no code.

**Why children don't write it:** `jar` is the default, so `shared` and `ticketing-app`
leave the line out.

**Note on Spring Boot:** the fat jar is still `packaging jar`. The Spring Boot Maven plugin
**repackages** the normal jar afterwards, adding the dependencies and a launcher.

**Interview line:** "`modelVersion` is the POM schema version, always 4.0.0. `packaging` says
what a module produces and which lifecycle steps run: `jar` for code modules, and `pom` for
parent or aggregator modules that hold only configuration."

---

## Q9. If we swap the order of the `<module>` lines, does Maven build `ticketing-app` first?

**Short answer:** **no**, as long as `ticketing-app` declares a dependency on `shared`.
Maven doesn't build in the order you list modules; it builds in **dependency order**.

**How it works (the reactor):**
1. Maven reads every module listed in `<modules>`.
2. It looks at each module's `<dependencies>` and `<parent>` and draws a graph:
   `ticketing-app → shared`.
3. It sorts the graph so that **every module is built after the modules it needs**.
   (The computer-science name is a *topological sort*.)
4. The order you wrote in `<modules>` is used **only as a tie-breaker**, for modules that
   don't depend on each other.

```
<modules> lists:          Maven builds:
  apps/ticketing-app        1. ticketing-parent
  libs/shared               2. shared          ← moved up, because the app needs it
                            3. ticketing-app
```

You can see the computed order at the top of every build, in the **Reactor Build Order**:

```
[INFO] Reactor Build Order:
[INFO] ticketing-parent    [pom]
[INFO] shared              [jar]
[INFO] ticketing-app       [jar]
```

**Why this matters:** `ticketing-app` compiles against `shared`'s classes. If the app were
built first, `com.ticketing.shared.*` wouldn't exist yet, and compilation would fail with
"package does not exist".

**Catch:** right now our child POMs are still empty, so `ticketing-app` doesn't declare
`shared` yet. Until it does, Maven sees no dependency and simply follows the listed order.
The dependency declaration is what makes the order correct, not the list.

**What breaks it:** a **cycle**. If `shared` also depended on `ticketing-app`, there would
be no valid order, and Maven stops with:
*"The projects in the reactor contain a cyclic reference."*
This is one more reason libs must never depend on apps.

**Proven by experiment (2026-12-01):** with `<modules>` listing `apps/ticketing-app` first,
`./mvnw validate` still printed:

```
Reactor Build Order:
ticketing-parent   [pom]
shared             [jar]
ticketing-app      [jar]
```

Prediction made before running: "parent → shared → app". Correct.

**Still list modules in a sensible order** (libs before apps). It reads naturally, and
it's the tie-breaker order.

**Interview line:** "The Maven reactor builds modules in topological order of their
dependencies, not the order listed in `<modules>`, which is only a tie-breaker. A dependency
cycle between modules fails the build, which is why dependencies must point one way only."

---

## Q10. What does `<relativePath>../../pom.xml</relativePath>` mean, and why two levels?

**Short answer:** it tells Maven **where to find the parent POM on disk**, starting from the
child's own folder. `..` means "go up one folder", so `../..` means "go up two folders".

**Walk it from `libs/shared/pom.xml`:**

```
ticketing/                  ← ../..  (2 up) → ticketing/pom.xml   ✔ the parent
├── pom.xml
├── libs/                   ← ..     (1 up) → libs/pom.xml        ✘ doesn't exist
│   └── shared/             ← start here
│       └── pom.xml
└── apps/
    └── ticketing-app/      ← also 2 deep → also ../../pom.xml
        └── pom.xml
```

Both children sit **two folders deep** (`libs/shared`, `apps/ticketing-app`), so both use
`../../pom.xml`.

**Why we must write it:** the **default** `relativePath` is `../pom.xml`, **one** level up.
That matches the classic flat layout (`ticketing/shared/`), but our grouped layout
(`libs/` and `apps/`) adds an extra level, so we have to say so explicitly.

**What happens if it's wrong:**
1. Maven looks at the path and finds no POM there, or a POM with different coordinates.
2. It then looks for the parent in the **local repository** (`~/.m2/repository`), then in
   **Maven Central**.
3. Our parent isn't published anywhere, so the build fails:
   *"Non-resolvable parent POM for com.ticketing:shared ... Could not find artifact
   com.ticketing:ticketing-parent:pom:0.1.0-SNAPSHOT"*.
4. Sneakier case: if you once ran `mvnw install`, an **old copy** of the parent sits in
   `~/.m2`. Maven silently uses that stale copy, and your latest parent changes seem to be
   "ignored". Correct `relativePath` values prevent this.

**Coordinates vs relativePath:** the `<parent>` coordinates say **which** POM is the parent
(identity). `relativePath` only says **where to look first** (location). Maven checks
that the POM it finds at the path has the same coordinates.

**Interview line:** "`relativePath` tells Maven where the parent POM lives relative to the
child. The default is one level up; our modules are nested two levels deep, so we set
`../../pom.xml`. If it's wrong, Maven falls back to the repositories and either fails or
uses a stale installed parent."

---

## Q11. `ticketing-app` depends on `shared` without a `<version>`. Where does the version come from?

**Short answer:** from the **parent's `<dependencyManagement>`**, but only if we put it
there. Right now the parent has no such entry, so the build **fails**.

**What happens without it:**

```
[ERROR] 'dependencies.dependency.version' for com.ticketing:shared:jar is missing.
```

Maven's rule: every dependency needs a version. It comes either from a `<version>` tag in
the dependency itself, or from a matching entry in `<dependencyManagement>` (inherited from
the parent). With neither, the POM is invalid.

**Two ways to fix it:**

| Option | Where | Code |
| --- | --- | --- |
| A | In the app's POM | `<version>${project.version}</version>` inside the dependency |
| B (chosen) | In the parent's `<dependencyManagement>` | an entry for `com.ticketing:shared` with `<version>${project.version}</version>`; the app writes no version |

**Why option B:**
- **One rule, no exceptions:** "children never write versions; all versions live in the
  parent." Easy to check in code review, and the same rule as for Spring or ArchUnit.
- **Phase 4:** five services will depend on `shared`. With B, each one just declares
  `com.ticketing:shared`; with A, each one repeats the version line.

**What `${project.version}` means:** a Maven **property**: "this project's version",
which is `0.1.0-SNAPSHOT`. Because all our modules share one version (inherited from the
parent), `shared` is always taken at **the same version as the current build**. When we bump
the version to `0.2.0-SNAPSHOT`, nothing else needs to change.

**Why not write `0.1.0-SNAPSHOT` directly?** Then every version bump means editing it in a
second place, and forgetting it makes the app compile against an **old `shared`**
(another stale-version trap).

**Connects to Q1:** this is `dependencyManagement` doing its exact job. The entry alone adds
`shared` to **nobody's** classpath. Only `ticketing-app`, which declares it, gets it.

**Interview line:** "A dependency without a version must be covered by dependencyManagement.
Even for our own modules we manage the version centrally, using `${project.version}`, so all
modules move together and children never contain version numbers."

---

## Q12. Why does only the app POM have a `<dependencies>` section? Does that mean the app depends on `shared`, but not the other way round?

**Short answer:** **yes, exactly.** A `<dependencies>` entry reads as **"I need this to
compile and run."** The arrow points from the module that *has* the entry to the module it
*names*:

```
ticketing-app  ──depends on──▶  shared
(has the entry)                 (has no entry naming the app)
```

**What each side can see:**

| | Can use classes from the other? | Why |
| --- | --- | --- |
| `ticketing-app` → `shared` | **Yes** | `shared.jar` is on the app's classpath |
| `shared` → `ticketing-app` | **No**, compile error | The app isn't on `shared`'s classpath; `import com.ticketing.SomeAppClass` → *"package does not exist"* |

**Why `shared` has no `<dependencies>` at all (for now):** it needs nothing yet. It will
get some later, but only **libraries** (for example Jackson for JSON), **never** an app or a
feature module.

**Why one-way is the design, not an accident:**
1. **Build order (Q9):** Maven builds `shared` first, because the app needs it.
2. **No cycles:** if `shared` also declared `ticketing-app`, Maven would stop with
   *"cyclic reference"*. There would be no valid build order.
3. **Reuse (Q7):** in Phase 4, five services depend on `shared`. If `shared` depended on
   the monolith, every service would drag the whole monolith along.

**A useful way to say it:** low-level, stable code (`shared`) knows nothing about high-level
code (apps). High-level code depends on low-level code. Dependencies point **towards
stability**.

**Interview line:** "A `<dependencies>` entry is a directed edge: the declaring module can
use the other, never the reverse. Our app depends on shared; shared depends on no module of
ours. That keeps the graph acyclic, fixes the build order, and lets every future service
reuse shared without pulling in the app."

---

## Q13. What does `distributionSha256Sum` in the Maven wrapper protect against?

**Short answer:** it guarantees that the Maven zip the wrapper downloads is **exactly the
file we expect, byte for byte**. If even one byte differs, the wrapper refuses to use it.
It protects against **corrupted downloads and tampered (malicious) downloads**.

**What a SHA-256 is:** a **fingerprint** of a file, a 64-character hex string computed
from every byte. Change one byte, and the fingerprint changes completely. It's practically
impossible to craft a different file with the same fingerprint.

```
apache-maven-3.9.16-bin.zip  →  SHA-256  →  5af3b743dd8b876b...e1d89ce
```

**How the check works:**
1. We compute the fingerprint once, from the official file, and commit it in
   `.mvn/wrapper/maven-wrapper.properties`.
2. On every machine (yours, a teammate's, CI), the wrapper downloads the zip and computes
   its fingerprint again.
3. If it matches, Maven is unpacked and used. If not, the build **stops** before running
   anything.

**What it protects against:**

| Threat | What happens without the check | With the check |
| --- | --- | --- |
| Corrupted or partial download (flaky Wi-Fi, a proxy cutting the file) | Strange, random build errors | Fails clearly: checksum mismatch |
| Compromised mirror or company proxy serving a modified zip | **Attacker's code runs inside your build**, with access to your source, env vars and secrets (for example the CI deploy token) | Blocked |
| Someone points the download URL elsewhere (for example the `MVNW_REPOURL` env var on a CI machine) | Silently downloads their Maven | Blocked, unless they also have our exact file |
| Man-in-the-middle on the network | Same as above | Blocked |

**Why it matters so much:** the build tool runs **before** any of your tests or checks.
Whoever controls the build tool controls everything after it. This is a **supply-chain
attack**: you don't attack the app, you attack the tools that build it. Real examples:
SolarWinds (2020, the build system was compromised) and the Codecov bash uploader (2021,
a modified download script stole CI secrets).

**What it does NOT protect against:** someone changing **both** the URL and the checksum in
the properties file. That's a code change in Git, so **code review** and Git history are
the protection there.

**Same idea elsewhere in this project:** `dependencyConvergence` (exact library versions),
pinned Docker image tags later in P0-T2, and gitleaks (secrets). They're all about the
same goal: **know exactly what goes into your build**.

**Interview line:** "The wrapper pins not just the Maven version but its SHA-256 checksum.
Every machine verifies the downloaded distribution before running it, so a corrupted or
tampered build tool fails fast instead of running inside our pipeline with access to our
secrets. It's a cheap defence against supply-chain attacks."

---

## Q14. Real bug we hit: the checksum line was silently ignored. Why?

**In short:**
- **Problem:** the last line of `maven-wrapper.properties` (the checksum) had no Enter after it.
- **Effect:** `mvnw` reads the file line by line and skips a last line with no Enter,
  so it never saw the checksum.
- **Result:** no error; Maven downloads **without** the security check. A silent failure.
- **Fix:** press Enter after the last line. Rule: every text file ends with a newline.

**What happened (2026-12-01):** `maven-wrapper.properties` had all 4 correct lines, but the
**last line had no newline at the end of the file**. Test of how `mvnw` reads the file:

```
$ while IFS="=" read -r key value; do echo "read line: $key"; done < .mvn/wrapper/maven-wrapper.properties
read line: wrapperVersion
read line: distributionType
read line: distributionUrl
```

`distributionSha256Sum` **never appears**. The shell's `read` returns "failed" on a final
line that has no newline, so the loop stops and that line is dropped.

**Why it's dangerous:** nothing fails. The build works, and the wrapper simply **skips the
checksum check**, because it thinks no checksum was given. The Q13 protection is off, and
nobody notices. A **silent failure** is worse than a loud one.

**Fix:** end every text file with a newline (press Enter after the last line). Better still,
make the editor do it. In Cursor/VS Code settings:
`"files.insertFinalNewline": true`.

**Also seen:** the file had Windows line endings (CRLF, `\r\n`). `mvnw` strips `\r`, so
it's harmless here, but other shell tools break on it. We'll add `.gitattributes`
(`eol=lf`) so Git normalises line endings for everyone.

**Lessons:**
1. Unix tools expect a text file to end with `\n` (POSIX defines a "line" that way).
2. A security check that can be **silently disabled** must be **tested**. Don't assume it
   ran; look for evidence. That's what Break-it drills are for.

**Interview line:** "We found our wrapper checksum was silently skipped because the
properties file lacked a trailing newline, so the shell's read loop dropped the last line.
The fix was trivial; the lesson is to verify that a security control actually fires, not
just that it's configured."

---

## Q15. What does `./mvnw -v` do?

**Short answer:** it prints **which Maven and which Java the build will use**, then exits.
It builds nothing. It's the first thing to run when a build behaves strangely.

**Each part of the command:**

| Part | Meaning |
| --- | --- |
| `./` | "In the current folder". Without it, the shell searches `PATH` and would find no `mvnw`. |
| `mvnw` | The wrapper script. PowerShell and cmd run `mvnw.cmd`; Git Bash, Linux and CI run `mvnw`. |
| `-v` | Short for `--version`. Passed through to Maven. |

**What happens:**
1. The wrapper reads `.mvn/wrapper/maven-wrapper.properties`.
2. If that Maven version isn't in `~/.m2/wrapper/dists/` yet, it downloads it and checks
   the SHA-256 (Q13).
3. It starts that Maven with `-v`.

**Reading the output (ours, 2026-12-01):**

```
Apache Maven 3.9.16                    ← Maven version: matches our properties file
Maven home: C:\Users\fastp\.m2\wrapper\dists\apache-maven-3.9.16\...   ← the wrapper's copy
Java version: 21.0.13.1, vendor: Microsoft, runtime: C:\Program Files\Microsoft\jdk-21...
                                       ← the JDK Maven runs on (comes from JAVA_HOME)
Default locale: en_IN, platform encoding: UTF-8   ← affects text and file encoding
OS name: "windows 11" ...
```

**When to use it:** to debug "works on my machine". Compare the `-v` output of both
machines first. Most of the time the difference is the **Java version** (wrong
`JAVA_HOME`) or the **platform encoding**.

**Interview line:** "`mvnw -v` shows the exact Maven and JDK a build will use. It's my first
check when builds differ between machines, because most of those problems are a different
JDK or encoding."

---

## Q16. Why take library versions from Spring Boot's parent instead of choosing each one ourselves?

**Short answer:** Spring Boot has already **tested hundreds of libraries together** and
publishes the exact versions that work with each other. If we pick versions one by one
from Maven Central, *we* become the people who must test every combination, and we won't.

**The problem it solves: libraries depend on each other.**

```
spring-boot 4.2.0 ─needs─▶ spring-core 7.x ─needs─▶ ...
logback-classic 1.6 ─needs─▶ slf4j-api 2.0.x
jackson-databind ─needs─▶ jackson-core (same version line)
```

Picking "the latest" of each one separately can produce a mix that **compiles but crashes at
runtime**. For example, Logback 1.6 with SLF4J 1.7: the app starts **with no logging at all**,
because SLF4J 1.x can't find a 2.x logging provider. Or Jackson modules at different versions
fail with `NoSuchMethodError`.

**What Spring Boot's parent gives us:**

| Benefit | Meaning |
| --- | --- |
| **Tested combination** | Every version in Boot 4.2.0 is run through Spring's own test suite *together* |
| **One number to upgrade** | Change `4.2.0` → `4.2.1`, and hundreds of versions move together, consistently |
| **Security patches** | Boot patch releases pick up fixed versions of libraries (for example Tomcat, Jackson CVEs) |
| **No versions in our POMs** | We write `spring-boot-starter-web` without a version; the parent supplies it |
| **Plugin defaults** | Compiler set to `java.version`, Surefire for tests, resource filtering, repackaging fat jars |

**Can we still override one version?** Yes. Boot exposes a property per library, for example
`<jackson-bom.version>`. Do it only for a reason (such as an urgent security fix), and
record the reason in an ADR. Every override is a combination Spring did **not** test.

**This is exactly Q1/Q11 one level up:** Spring's parent is a big `dependencyManagement`
(a "BOM", Bill of Materials). It adds **nothing** to our classpath. We still declare
what we use; it only answers "which version?".

**The alternative, and why we didn't pick it:** instead of making Spring our parent, we
could **import** its BOM inside our `dependencyManagement` (`<scope>import</scope>`). That
keeps the `<parent>` slot free (useful if a company forces its own corporate parent),
but we lose Spring's plugin defaults and must configure the compiler, Surefire and
repackaging ourselves. We have no corporate parent, so the starter parent is simpler.

**Interview line:** "I take versions from the Spring Boot BOM because it's a tested,
compatible set. Upgrading means changing one number, and I avoid runtime failures like
`NoSuchMethodError` from mismatched transitive dependencies. I override a managed version
only with a documented reason."


---

## Q17. Why does `TicketingApplication` sit in the root package `com.ticketing`?

**Short answer:** `@SpringBootApplication` scans for Spring beans **starting from its own
package and going down** into sub-packages. In the root package, it sees **every** module.
In a sub-package, it would miss all the sibling modules.

**How the scan works:** `@SpringBootApplication` includes `@ComponentScan`. With no
arguments, that scans **the package of the annotated class and everything below it**,
looking for `@Component`, `@Service`, `@RestController`, `@Repository`, `@Configuration`
and so on.

**Correct: main class in `com.ticketing`:**

```
com.ticketing                       ← TicketingApplication: scan starts here
├── com.ticketing.catalog           ✔ found
├── com.ticketing.booking           ✔ found
│   └── com.ticketing.booking.internal  ✔ found
└── com.ticketing.payment           ✔ found
```

**Wrong: main class in `com.ticketing.app`:**

```
com.ticketing
├── com.ticketing.app               ← TicketingApplication: scan starts here
├── com.ticketing.catalog           ✘ NOT scanned (sibling, not below)
├── com.ticketing.booking           ✘ NOT scanned
└── com.ticketing.payment           ✘ NOT scanned
```

**What failure looks like:** the app **starts without errors** (nothing complains about
beans it never looked for), but then:
- endpoints return **404**, because the `@RestController` classes were never registered;
- or startup fails with *"No qualifying bean of type 'BookingService' available"*, when
  something that *was* found injects a bean that wasn't.

Classic symptom: "my controller exists, but its URL gives 404".

**The same rule applies to JPA:** `@SpringBootApplication` also decides where Spring Data
looks for `@Entity` classes and repositories. Entities outside that package tree give
*"Not a managed type"* errors.

**Could we fix it another way?** Yes, with `@SpringBootApplication(scanBasePackages = "com.ticketing")`
plus `@EntityScan` and `@EnableJpaRepositories`. But that's three settings to keep in sync
instead of zero. **Convention: put the main class in the root package.**

**Interview line:** "Spring Boot's component scan starts at the main class's package and goes
down. Putting the main class in the root package means every module beneath it is picked
up automatically. In a sub-package, sibling modules are silently skipped: the app starts,
but controllers 404 or beans are missing."

---

## Q18. What does `<scope>test</scope>` do? Do test jars end up in the fat jar?

**Short answer:** a **test-scoped** dependency is available **only to `src/test`**: for
compiling and running tests. `src/main` can't see it, and it is **not packaged** into the
fat jar. So JUnit, Mockito and ArchUnit never reach production.

**The common scopes:**

| Scope | `src/main` compiles with it? | Tests use it? | Inside the fat jar (runtime)? | Example |
| --- | --- | --- | --- | --- |
| `compile` (default) | Yes | Yes | **Yes** | `spring-boot-starter`, `shared` |
| `test` | **No** | Yes | **No** | JUnit, Mockito, ArchUnit, Testcontainers |
| `runtime` | No | Yes | Yes | JDBC driver (`postgresql`): code uses only the JDBC API |
| `provided` | Yes | Yes | No | Something the server supplies (for example the Servlet API in an old WAR) |

**What breaks if you get it wrong:**

1. **Forgetting `test` scope** on JUnit or Mockito → they're packaged into production:
   - a bigger jar and slower start;
   - more libraries that could have security holes (CVEs) in production;
   - production code can accidentally `import org.mockito...` and it compiles.
2. **Using a test class from `src/main`** with the scope correct → **compile error**:
   *"package org.junit.jupiter.api does not exist"*. That's the scope protecting you.

**How to check what's packaged:** `./mvnw dependency:tree` shows each dependency with its
scope, for example `org.junit.jupiter:junit-jupiter:jar:6.x:test`. Inside the fat jar,
`BOOT-INF/lib/` contains **only** compile and runtime jars.

**Scope also flows to transitive dependencies:** everything that `spring-boot-starter-test`
pulls in (JUnit, AssertJ, Mockito, Hamcrest...) is test-scoped too. One `test` line keeps
the whole tree out of production.

**Interview line:** "Test scope puts a dependency on the test classpath only. Production
code can't compile against it, and it's excluded from the packaged artifact, so test tools
like Mockito never ship. I use runtime scope for things like JDBC drivers that code doesn't
reference directly."

---

## Q19. Why can't Java's `public`/`private` stop one module from using another module's internal classes?

**Short answer:** Java visibility works per **class** and per **package**, but our modules
span **several packages**. To be usable *across its own packages*, an internal class has to
be `public`, and `public` means **everyone**, including other modules. Java has no
"visible only inside my module" keyword for this.

**Java's four access levels:**

| Modifier | Visible to |
| --- | --- |
| `private` | The same class only |
| (none) "package-private" | The same **package** only (not sub-packages!) |
| `protected` | Same package + subclasses |
| `public` | **Everyone** |

**Why that's not enough for us:** a module looks like this:

```
com.ticketing.payments              ← PaymentFacade (public API for other modules)
com.ticketing.payments.internal     ← DefaultPaymentFacade, PaymentRepository
```

- Code in `payments` needs `PaymentRepository` from `payments.internal`.
- In Java, `payments` and `payments.internal` are **two unrelated packages**. There's no
  parent/child relationship, despite the dots.
- So package-private won't work; `PaymentRepository` has to be **`public`**.
- And now `com.ticketing.orders.OrderService` can use it too. Java can't tell
  "my own module" from "another module".

That's exactly our fixture: `PaymentRepository` is `public`, so `OrderService` compiles.

**Ways to enforce module boundaries, and why we use ArchUnit:**

| Option | How | Why not (for now) |
| --- | --- | --- |
| Separate Maven module per feature | `booking`, `payments` as their own jars | The compiler enforces it, but 10+ POMs and slow builds for a monolith |
| Java Platform Module System (`module-info.java`) | `exports com.ticketing.payments;` hides other packages | Works per **jar**, and we have one jar; awkward with Spring reflection |
| **ArchUnit test** (chosen) | A unit test reads the compiled classes and checks the rule | Runs in every build; the violation is caught at test time, not compile time |
| Spring Modulith | ArchUnit-based checks built for Spring modules | A good option later; it's in our test stack list (SPEC 3) |

**Key idea:** where the **language** can't express a rule, we write it as a **test**. Then it's
checked on every build, not left to code review.

**Interview line:** "Java visibility is per class or package, but a module spans several
packages, so internal classes must be public, and then every module can use them. We
enforce module boundaries with ArchUnit tests: the rule is code, so it runs in every build
instead of relying on reviewers."

---

## Q20. What are the folders and files we added under `src/test` (the fixtures)?

**Short answer:** they are a **fake mini-project with a deliberate mistake in it**. We use it
to prove that our architecture rule really **catches** that mistake. Think of a **fire drill**:
you light a small, controlled fire to check the alarm rings before a real fire happens.

**The problem they solve:** our real code (`com.ticketing`) has **no modules yet**, so there's
nothing to check. A rule that checks nothing always passes, and we'd never know whether it
works. So we build a tiny fake world where we **know** a violation exists, and test the rule
against it.

**The folder tree, piece by piece:**

```
apps/ticketing-app/src/test/java/
└── com/ticketing/architecture/                ← (1) everything about architecture tests
    ├── ModuleRulesTest.java                   ← (4) the test: "rule must catch the violation"
    └── fixtures/                              ← (2) fake code used only by tests
        └── internalaccess/                    ← (3) one scenario = one fake "project root"
            ├── payments/                      ←     fake module "payments"
            │   └── internal/                  ←     payments' hidden part
            │       └── PaymentRepository.java ←     a class that should stay private to payments
            └── orders/                        ←     fake module "orders"
                └── OrderService.java          ←     uses PaymentRepository → the VIOLATION ✘
```

| # | Folder / file | Why it exists |
| --- | --- | --- |
| 1 | `architecture/` | Groups all architecture tests and their helpers in one place |
| 2 | `fixtures/` | "Fixture" = fixed, known test data. Here the data is *code*. Under `src/test`, so it **never ships** (Q2) |
| 3 | `internalaccess/` | The scenario's name: "internal access violation". It plays the role of `com.ticketing` for this fake world |
| 4 | `ModuleRulesTest.java` | Runs the rule against the fake world and expects it to **fail** |

**Mapping fake to real:**

| Fake (fixture) | Real (later, in Phase 1) |
| --- | --- |
| `...fixtures.internalaccess` | `com.ticketing` |
| `...internalaccess.payments` | `com.ticketing.payment` |
| `...internalaccess.payments.internal.PaymentRepository` | `com.ticketing.payment.internal.PaymentRepository` |
| `...internalaccess.orders.OrderService` | `com.ticketing.booking.BookingService` |

**Why `OrderService` is the "crime":** the rule says *only payments may use
`payments.internal`*. `OrderService` belongs to `orders`, yet it does
`new PaymentRepository().save()`. That's a module reaching into another module's
private parts. Java allows it (Q19); our rule must not.

**The plan in three steps:**
1. **Fixtures** (done): a fake world with one known violation.
2. **Test** (next): "check the rule on the fake world → it must throw an error naming
   `OrderService` and `PaymentRepository`". The rule doesn't exist yet → **red**.
3. **Rule** (after): write `ModuleRules` until the test is **green**. Then apply the same rule
   to the real `com.ticketing` code.

**Later we add more scenarios** next to `internalaccess/`, each its own small fake world:
a compliant one (no violation → the rule must pass), and one with a cycle.

**Interview line:** "A rule that checks nothing always passes, so I test my architecture
rules against fixtures: tiny fake modules with a known violation. If the rule doesn't flag
them, the rule is broken. It's a fire drill for the alarm."

---

## Q21. Why make the test fail twice (compile error, then a deliberately wrong rule)?

**Short answer:** a test is only useful if it **fails when the code is wrong**. We proved
that in two steps before writing the real rule.

| Stage | What we had | Result | What it proves |
| --- | --- | --- | --- |
| Red 1 | Test, no `ModuleRules` class | `cannot find symbol: class ModuleRules` (compile error, no test ran) | Only that the class is missing. Weak. |
| Red 2 | `ModuleRules` with a useless rule (`should().bePublic()`) | `Tests run: 1, Failures: 1` / `Expecting code to raise a throwable.` | **The test catches a rule that doesn't detect the violation.** Strong. |
| Green (next) | The real rule | Test passes | The rule detects the violation |

**Reading the Red 2 output (2026-12-01):**

```
[ERROR] Tests run: 1, Failures: 1, Errors: 0, Skipped: 0
java.lang.AssertionError:
Expecting code to raise a throwable.
    at ...ModuleRulesTest.should_fail_when_moduleAccessesAnotherModulesInternalPackage(ModuleRulesTest.java:23)
```

- `Failures: 1` = an **assertion** failed (the test ran and its expectation was not met).
  `Errors` would mean the test crashed with an unexpected exception instead.
- `Expecting code to raise a throwable` = AssertJ's `assertThatThrownBy` expected the rule
  check to throw, but it didn't. The useless rule found nothing wrong.

**Why it matters:** a test that can never fail is worse than no test, because it gives false
confidence. Seeing it fail for the **right reason** proves it actually tests something.
This is the "red" in **red → green → refactor** (TDD).

**Interview line:** "Before making a test pass, I make sure it fails for the right reason: an
assertion failure, not just a compile error. Otherwise I can't tell whether the test really
checks the behaviour."

---

## Q22. How does `moduleOf(packageName)` work? (traced line by line)

**Purpose:** given a package name, return **which module it belongs to**: the first package
segment below the root. The architecture rule needs this to decide whether two classes are
in the same module.

```java
String moduleOf(String packageName) {
  if (packageName.equals(root)) {             // (A) the root itself → no module
    return "";
  }
  String prefix = root + ".";                 // (B) "com.ticketing."
  if (!packageName.startsWith(prefix)) {      // (C) outside our code → return unchanged
    return packageName;
  }
  String rest = packageName.substring(prefix.length());  // (D) cut off the root
  int dot = rest.indexOf('.');                            // (E) end of the first segment
  return dot < 0 ? rest : rest.substring(0, dot);         // (F) keep only the first segment
}
```

**Expected results (root = `com.ticketing`):**

| Input | Result | Exits at |
| --- | --- | --- |
| `com.ticketing` | `""` | (A) |
| `org.springframework.boot` | `org.springframework.boot` | (C) |
| `com.ticketing.booking` | `booking` | (F), no dot |
| `com.ticketing.booking.internal` | `booking` | (F), with a dot |
| `com.ticketing.payments.internal.db` | `payments` | (F), with a dot |

**Trace 1: `com.ticketing.payments.internal.db`**

| Step | Value |
| --- | --- |
| (A) equals root? | no |
| (B) prefix | `com.ticketing.` (14 chars) |
| (C) starts with prefix? | yes, continue |
| (D) `rest = substring(14)` | `payments.internal.db` |
| (E) `indexOf('.')` | `8` (`payments` is positions 0–7, the dot is 8) |
| (F) `dot < 0`? no → `substring(0, 8)` | **`payments`** |

```
com.ticketing.payments.internal.db
└── prefix ──┘└────── rest ───────┘
              payments.internal.db
              └──────┘↑ dot = 8  → substring(0, 8) = "payments"
```

**Trace 2: `com.ticketing.booking`** (no sub-package)

| Step | Value |
| --- | --- |
| (A) equals root? | no |
| (C) starts with `com.ticketing.`? | yes, continue |
| (D) `rest` | `booking` |
| (E) `indexOf('.')` | **`-1`**: there is no dot in `booking`, and Java returns `-1` for "not found" |
| (F) `dot < 0`? **yes** → return `rest` | **`booking`** |

**Java pieces used:**

| Code | Meaning |
| --- | --- |
| `s.equals(x)` | Same text? (Never use `==` for strings: it compares object identity.) |
| `s.startsWith(p)` | Does `s` begin with `p`? |
| `s.substring(n)` | Everything from position `n` to the end (positions start at 0) |
| `s.substring(a, b)` | Characters from position `a` up to, **not including**, `b` |
| `s.indexOf('.')` | Position of the first `.`, or **`-1`** if there is none |
| `cond ? a : b` | Ternary operator: `a` if `cond` is true, else `b` |

**Why `root + "."` and not just `root`?** Without the dot, `com.ticketingfoo.x` would also
"start with" `com.ticketing` and be treated as ours. The dot makes us match **whole
segments** only.

**Edge cases are exactly where bugs hide:** the root itself, no dot, outside packages. Each
gets its own unit test in the next step.

---

## Q23. How does the real rule `internalPackagesAreModulePrivate` work? (plain words)

**The rule in one sentence:** for every class inside some module's `.internal` package,
look at **every class that uses it**; if the user is from a **different module**, report
a violation.

```java
classes()
    .that().resideInAPackage(root + ".*.internal..")   // (1) pick: all internal classes
    .should(beUsedOnlyFromTheirOwnModule())            // (2) check each one with our condition
    .allowEmptyShould(true);                           // (3) OK if there are none yet
```

**(1) Which classes are checked:** `root + ".*.internal.."` is an ArchUnit package pattern.

| Pattern part | Means |
| --- | --- |
| `*` | exactly one package segment: the module name (`payments`, `booking`) |
| `.internal` | literally `internal` |
| `..` at the end | plus any sub-packages below it |

So `com.ticketing.payments.internal.PaymentRepository` is picked;
`com.ticketing.payments.PaymentFacade` is not, because it's the module's public API.

**(2) The condition, in plain steps** (for one internal class, say `PaymentRepository`):

1. `ownModule = moduleOf(its package)` → `payments`.
2. `getDirectDependenciesToSelf()` → every place **another class uses this one**
   (calls a method, calls `new`, has a field of this type...). ArchUnit gets this from
   the compiled bytecode.
3. For each use: `callerModule = moduleOf(caller's package)` → `orders`.
4. `payments` ≠ `orders` → `events.add(violated(...))`: record a violation with a
   readable description, for example
   *"Method <OrderService.place()> calls constructor <PaymentRepository.<init>()>"*.

If any violation is recorded, `check(...)` throws an `AssertionError` listing all of them.
That's exactly what our test expects.

**This is where `moduleOf` (Q22) is used:** it turns two package names into two module
names so they can be compared.

**(3) `allowEmptyShould(true)`:** our real `com.ticketing` has **no** internal packages yet.
By default ArchUnit fails a rule that matched **zero** classes (to protect against typos
in patterns). We allow it here because modules arrive in Phase 1. Our fixture test is what
proves the rule still works (Q20/Q21).

**Words you'll meet:**

| ArchUnit term | Plain meaning |
| --- | --- |
| `JavaClass` | One compiled class, as ArchUnit sees it |
| `Dependency` | "Class A uses class B" (origin = A, target = B) |
| `ArchCondition` | A custom check ArchUnit runs on each selected class |
| `ConditionEvents` | The list where violations are collected |

**Interview line:** "The rule selects every class in a module's internal package, walks all
the classes that depend on it, and fails if any caller belongs to a different module. Module
identity is just the first package segment under the root."

---

## Q24. Drill 2: pinning `slf4j-api:1.7.36`. Which gate catches it, and why is it dangerous?

**Short answer:** the **Maven Enforcer's `dependencyConvergence` rule** catches it at
`validate`, before anything compiles. Without that gate, the app would start with **SLF4J
1.7 next to Logback 1.6** and silently **lose its logging**.

**What we're doing:** in the app POM, declaring `org.slf4j:slf4j-api` **with an explicit old
version**, `1.7.36`, which breaks our "children never write versions" rule.

**Why two versions appear:** the same library now arrives by two paths:

```
ticketing-app
├── org.slf4j:slf4j-api:1.7.36                       ← path 1: our direct declaration
└── spring-boot-starter
    └── spring-boot-starter-logging
        └── ch.qos.logback:logback-classic:1.6.x
            └── org.slf4j:slf4j-api:2.0.x            ← path 2: what Logback needs
```

**What plain Maven would do:** pick **one** version using **"nearest wins"**, which takes
the version closest to our project in the tree. Path 1 is depth 1, path 2 is depth 4, so
**1.7.36 wins**, with no error and no warning.

**Why that breaks at runtime:**
- SLF4J is the logging **API** (what code calls: `log.info(...)`). Logback is the
  **implementation** (what actually writes the lines).
- SLF4J **2.x** finds its implementation through Java's `ServiceLoader`. SLF4J **1.7** looks
  for an old class, `org.slf4j.impl.StaticLoggerBinder`, which Logback 1.6 doesn't have.
- Result at startup:
  `SLF4J: Failed to load class "org.slf4j.impl.StaticLoggerBinder". Defaulting to
  no-operation (NOP) logger implementation`.
- **NOP = no operation**: every `log.info(...)` and `log.error(...)` that goes through SLF4J
  is **silently thrown away**. The app runs, but in production you're blind exactly when
  something goes wrong.

**What the enforcer does instead:** `dependencyConvergence` checks that **every path agrees
on one version**. Two paths disagree here, so it fails the build with:

```
Dependency convergence error for org.slf4j:slf4j-api:jar:1.7.36. Paths to dependency are:
+-com.ticketing:ticketing-app
  +-org.slf4j:slf4j-api:jar:1.7.36
and
+-com.ticketing:ticketing-app
  +-org.springframework.boot:spring-boot-starter:4.2.0
    +-org.springframework.boot:spring-boot-starter-logging:4.2.0
      +-ch.qos.logback:logback-classic:1.6.x
        +-org.slf4j:slf4j-api:jar:2.0.x
```

It prints **both paths**, so you can see exactly who wants which version.

**How to fix it properly:** remove the `<version>` (let Spring's BOM decide, Q16). If you
truly need a different version, override Spring's property for it in the parent, and record
the reason in an ADR.

**General lesson:** a version conflict is **loud** if a tool checks for it, and **silent** if
you rely on Maven's default. Prefer gates that fail the build over defaults that guess.

**Interview line:** "Maven resolves version conflicts by nearest-wins, which can silently pick
an incompatible version. For example, SLF4J 1.7 next to Logback 1.6 gives a no-op logger, and
you lose all logs. We run the Enforcer's dependencyConvergence rule, so any conflict fails the
build and shows both dependency paths."

---

## Q25. Drill 3: Maven on JDK 17. Why do we need both an enforcer Java rule AND a toolchain?

**What happened (2026-12-01):** with `JAVA_HOME` pointing at JDK 17:

```
Rule 1: org.apache.maven.enforcer.rules.version.RequireJavaVersion failed with message:
Maven must run on JDK 21+. Point JAVA_HOME at a JDK 21.
ticketing-parent ... FAILURE
shared ............. SKIPPED
ticketing-app ...... SKIPPED
```

The very first module failed in its first step, so nothing else ran.

**Short answer:** a Maven build uses **two JVMs**, and each needs its own guard.

| JVM | Runs | Chosen by | Guarded by |
| --- | --- | --- | --- |
| **Maven's own JVM** | Maven and **every plugin** (enforcer, Spotless, Checkstyle, JaCoCo...) | `JAVA_HOME` | Enforcer `requireJavaVersion [21,)` |
| **The toolchain JDK** | `javac` (compiling) and the **test JVM** (Surefire) | Toolchains plugin `[21,22)` | The toolchains plugin itself |

**Why the toolchain alone isn't enough:** in an earlier attempt (before we restarted), the
build had only the toolchain. With `JAVA_HOME` = 17, the toolchain correctly found JDK 21 for
compiling, but then **Checkstyle crashed**:

```
UnsupportedClassVersionError: com/puppycrawl/tools/checkstyle/api/CheckstyleException has been
compiled by a more recent version of the Java Runtime (class file version 65.0), this version
of the Java Runtime only recognizes class file versions up to 61.0
```

- Class file version **65 = Java 21**, **61 = Java 17**. Checkstyle 14 is built for Java 21,
  but it ran inside Maven's JVM, which was 17.
- That error is confusing. The enforcer rule turns it into **one clear sentence at the very
  start**: "Maven must run on JDK 21+."

**Why keep the toolchain then?** If someone runs Maven on a *newer* JDK (say 25), the
enforcer accepts it (`[21,)`), but the toolchain still compiles and tests on **exactly 21**,
the same as CI. Same bytecode, same test behaviour, everywhere.

**Lesson: fail fast with a readable message.** A check at the start of the build that says
exactly what to fix beats a cryptic crash ten minutes later.

**Interview line:** "Maven plugins run in Maven's own JVM, while compilation and tests can use
a toolchain JDK. We guard both: the enforcer requires Maven to run on 21+, with a clear
message, and the toolchain pins compile and test to exactly 21, so every machine and CI
produce identical results."

## Q26. `validate`, `compile`, `test`, `verify`, `clean`... why so many commands, and when do I use which?

**The key idea: Maven has a fixed list of steps, called the lifecycle.** Each command names
**how far down the list to go**. Maven always runs **every step before it, too**.

```
validate → compile → test-compile → test → package → verify → install → deploy
   1          2           3           4        5          6         7         8
```

So `./mvnw test` actually runs validate, compile, test-compile **and** test. `./mvnw verify`
runs all of those plus package and verify. **A later command always includes the earlier
ones.** That's why it's called a lifecycle and not a menu.

### What each step does, in our project

| Phase | What happens | Plugins of ours that run here |
| --- | --- | --- |
| `validate` | Read and check the POMs, work out the build order | Enforcer (Maven, JDK, convergence), toolchains |
| `compile` | `src/main/java` → `target/classes` | compiler |
| `test-compile` | `src/test/java` → `target/test-classes` | compiler |
| `test` | Run the unit tests | Surefire (our 6 tests), JaCoCo agent attached |
| `package` | Build the jar | jar, then Spring Boot `repackage` (fat jar) |
| `verify` | Quality checks on the finished result | Spotless check, Checkstyle, JaCoCo report |
| `install` | Copy the jar into `~/.m2/repository` on your machine | (not used yet) |
| `deploy` | Upload the jar to a shared repository server | (never, for this project) |

### Which command we used, and why at that moment

| Command | When we used it | Why that one and not more |
| --- | --- | --- |
| `./mvnw -v` | Right after setting up the wrapper; after the JDK 17 drill | It doesn't build anything. It only prints which **Maven** and **JDK** will be used. It's the first thing to check when "the build behaves strangely". |
| `./mvnw validate` | After writing the POMs, before any Java existed | The fastest check that the POMs are valid; it showed the **reactor build order** (Q9). Also Drill 3, because the enforcer fails right here. |
| `./mvnw compile` | After writing `TicketingApplication` | Does the main code compile? No tests are needed yet. |
| `./mvnw test-compile` | After creating the test files, before they could pass | TDD **red 1**: proved the test doesn't compile without `ModuleRules` (Q21). |
| `./mvnw test` | While building the ArchUnit rule (red 2 → green) | Runs the tests, skips packaging and the style checks, so it's a faster loop while coding. |
| `./mvnw verify` | Every "is everything OK?" check, and all the drills | **Everything**: the tests plus all the quality gates. This is the command CI runs and the one in "Definition of Done". |
| `./mvnw clean verify` | After deleting the Drill 1 files; after adding the Boot plugin | `clean` deletes `target/` first, so no old `.class` files or jars are left behind. Use it when you **removed** something, or when results look suspicious. |
| `./mvnw spotless:apply` | Drill 4 | Not a phase: a single **goal** (see below) that **fixes** formatting. `verify` only *checks* it. |

### Phases vs goals (`verify` vs `spotless:apply`)

- **Phase** (`compile`, `test`, `verify`...): a *step in the lifecycle*. Maven runs every
  plugin bound to that step and to all the steps before it.
- **Goal** (`plugin:goal`, with a colon, like `spotless:apply` or `dependency:tree`): runs
  **one plugin action on its own**, without walking through the lifecycle.

Plugins are *bound* to phases. For example, Spotless's `check` goal is bound to `verify`.
That's why formatting failed during `verify` in Drill 4, but `compile` and `test` didn't care.

### `clean` is special

`clean` belongs to a separate, tiny lifecycle: it just deletes `target/`. That's why you
combine it: `./mvnw clean verify` = "delete the old output, then do a full build".

### Cheat sheet: which command for which situation

| Situation | Command |
| --- | --- |
| "Which Java/Maven is this using?" | `./mvnw -v` |
| "Did I break a POM?" | `./mvnw validate` |
| "Does it compile?" | `./mvnw compile` |
| Coding and want a quick test loop | `./mvnw test` |
| One test class only | `./mvnw test -Dtest=ModuleRulesTest` |
| **Before every commit / "am I done?"** | **`./mvnw verify`** |
| Deleted or renamed files, weird results | `./mvnw clean verify` |
| Formatting failed | `./mvnw spotless:apply`, then `verify` again |
| "Where does this jar version come from?" | `./mvnw dependency:tree` |
| "What does this module really inherit?" | `./mvnw help:effective-pom` |
| Build failed in one module, continue from it | `./mvnw verify -rf :ticketing-app` (the hint Maven prints) |

**Rule of thumb:** use `test` while coding, `verify` before committing, and `clean verify` when
something looks odd or after deleting files.

**Interview line:** "Maven's lifecycle is ordered: asking for a phase runs every phase before
it. So `verify` compiles, tests, packages and then runs our quality gates. That's the single
command both developers and CI run. Goals like `spotless:apply` run one plugin action outside
the lifecycle."

## Q27. Quiz Q3, tested for real: what if a child POM pins an old `jackson-databind:2.12.0`?

Tested on a throwaway copy of the project (2026-12-01). **Surprise: no gate caught it.**

```
Rule 2: ...DependencyConvergence passed
Tests run: 6, Failures: 0
dependency:tree -Dverbose:
\- jackson-databind:2.12.0                           ← our explicit version wins
   +- jackson-annotations:2.21  (version managed from 2.12.0)   ← Boot's BOM wins
   \- jackson-core:2.21.8       (version managed from 2.12.0)   ← Boot's BOM wins
```

**Why convergence didn't fire:** convergence only fails when *two paths* resolve *the same
artifact* to different versions. Here each artifact has one version, but they come from
**different releases**: databind 2.12 with core 2.21. The `dependencyManagement` from the
Spring Boot BOM silently rewrote databind's own dependencies. The set *converges*, but it
isn't *consistent*.

**What would happen in production:** as soon as Jackson is actually used (Phase 1 REST
endpoints), databind 2.12 calls methods in core 2.21 that were changed or removed, giving
`NoSuchMethodError` or `NoClassDefFoundError` at runtime, possibly only on some requests.
Also, databind 2.12.0 has known deserialization CVEs.

**What catches it instead:**
- The ADR-001 rule "child modules never write `<version>`", enforced in **code review**.
- Later in CI: a dependency vulnerability scan (e.g. OWASP Dependency-Check or Trivy) flags
  the CVEs, and Dependabot or Renovate proposes upgrades.
- A test that actually serializes JSON would fail at runtime (from Phase 1).

**Lesson:** every gate covers a specific failure, not "all version problems". Know what each
gate checks, and what it doesn't.

**Side finding:** in the copy (no `.git`), Spotless also failed on `TicketingApplication`
because of line endings. Without git, Spotless falls back to Windows CRLF. In our repo,
`.gitattributes` (`eol=lf`) makes it expect LF. That's real proof of why `.gitattributes` exists.
