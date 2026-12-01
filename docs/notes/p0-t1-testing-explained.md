# P0-T1 Testing Explained: the architecture tests, start to finish

These notes cover everything about **testing** in P0-T1: what we tested, how, why, and what to
remember for an interview. Read sections 1–4 first. They give you 80% of the value.

Legend: **[MUST]** = know it and say it in an interview · **[UNDERSTAND]** = be able to explain
it if asked · **[PLUMBING]** = know it exists; don't memorize the code.

---

## 1. The problem we are solving [MUST]

Our app is a **modular monolith**: one deployable jar, split into modules by package.

```
com.ticketing.booking            ← module "booking" (public API)
com.ticketing.booking.internal   ← booking's private implementation
com.ticketing.payments           ← module "payments" (public API)
com.ticketing.payments.internal  ← payments' private implementation
```

**Rule (SPEC 0.6):** a module may use another module's **public API**, but never its
`.internal` package. Also, modules must not depend on each other in a **cycle**.

**Why Java can't enforce this:** internal classes must be `public`, because other packages
*inside the same module* need them (`payments` → `payments.internal`). Java has no
"public only to my module" for plain packages, so `booking` can import
`payments.internal.X` and it compiles. Drill 1 proved it.

**So we enforce the rule with a test** that runs on every `./mvnw verify`. If anyone breaks
the boundary, the build fails.

**Why it matters:** if module boundaries erode, you can never split a module into its own
service later (Phase 4). Every shortcut through `.internal` becomes coupling you have to undo.

---

## 2. The big idea: two kinds of tests [MUST]

This is the part most people miss. We have **two test classes with two different jobs**.

| | `ModuleRulesTest` | `ModuleBoundaryTest` |
| --- | --- | --- |
| **Question it answers** | "Does our rule *work*?" | "Does *our real code* follow the rule?" |
| **Checks** | Small fake projects (fixtures) | The real `com.ticketing` code in `src/main` |
| **Expected result** | Some cases must **fail**, others must **pass** | Must always **pass** |
| **Tests** | 4 | 2 |
| **When it goes red** | Someone broke the rule itself | Someone broke a module boundary |

**Why do we need `ModuleRulesTest` at all?**
A rule that matches nothing **always passes**. Today our real code has **no** modules yet,
only `TicketingApplication`, so `ModuleBoundaryTest` would pass even if the rule were
completely broken. A test that can never fail proves nothing.

So we **test the test**: we build tiny fake projects where we *know* the right answer
(fixtures), and check that the rule says "violation" for the bad ones and "OK" for the
good ones.

> Interview line: "An architecture rule that matches nothing always passes, so I tested the
> rule itself against fixtures with known violations, the same way you'd test any other code."

---

## 3. The files and what each one does [MUST]

All in `apps/ticketing-app/src/test/java/com/ticketing/architecture/`:

```
ModuleRules.java          THE RULES (the code under test). Two rules + the moduleOf helper.
ModuleRulesTest.java      Tests the rules against fixtures            (4 tests)
ModuleBoundaryTest.java   Applies the rules to the real code          (2 tests)
fixtures/
  internalaccess/         ✘ BAD: orders uses payments.internal        → rule must FAIL
    orders/OrderService.java
    payments/internal/PaymentRepository.java
  compliant/              ✔ GOOD: orders uses only payments' API      → rule must PASS
    orders/OrderService.java
    payments/PaymentFacade.java                 (public API: an interface)
    payments/internal/DefaultPaymentFacade.java (same module using its internal: allowed)
    payments/internal/PaymentRepository.java
  cycle/                  ✘ BAD: orders → payments → orders           → cycle rule must FAIL
    orders/OrderService.java
    payments/PaymentService.java
```

**Why is `ModuleRules` a separate class instead of rules written inside the test?**
So that **both** test classes use the **same** rule objects. The thing we tested on fixtures is
exactly the thing that guards production. If each test wrote its own rule, you'd be testing
one rule and shipping another.

**Why does `ModuleRules` take `root` in its constructor?**
The real code lives under `com.ticketing`. Each fixture lives under its own root, for example
`com.ticketing.architecture.fixtures.internalaccess`. Passing the root lets the same rule
run on any "project".

```java
new ModuleRules("com.ticketing")                                         // production
new ModuleRules("com.ticketing.architecture.fixtures.internalaccess")    // a fixture
```

---

## 4. The tools [MUST for JUnit/AssertJ, UNDERSTAND for ArchUnit]

| Tool | What it does | Where you saw it |
| --- | --- | --- |
| **JUnit 5 (Jupiter)** | Finds and runs test methods (`@Test`) | `ModuleRulesTest` |
| **AssertJ** | Readable assertions: `assertThat(x).isEqualTo(y)` | All 4 tests |
| **ArchUnit** | Reads compiled `.class` files and checks rules about dependencies | `ModuleRules`, `ModuleBoundaryTest` |
| **Surefire** (Maven plugin) | Runs all tests during `./mvnw test` / `verify`; fails the build on a failure | Build output: `Tests run: 6` |

All of these are **test scope** in the POM (`<scope>test</scope>`): they're on the classpath
for `src/test` only and **never** go into the production jar.

**Key ArchUnit fact [UNDERSTAND]:** ArchUnit reads **bytecode** (`.class` files in
`target/`), not your `.java` source. That's why:
- the fixtures must compile (they live in `src/test/java`),
- after deleting a source file you run `./mvnw clean verify`, because an old `.class` file left
  in `target/` would still be scanned.

---

## 5. How we built it: TDD, red → red → green [MUST]

We wrote the test **before** the rule. The order matters, and each step proved something.

| Step | What we had | Result | What it proved |
| --- | --- | --- | --- |
| **Red 1** | Test only, no `ModuleRules` class | `cannot find symbol: class ModuleRules` | The test really uses the class (compile error = red) |
| **Red 2** | A deliberately **useless** rule | `Tests run: 1, Failures: 1 ... Expecting code to raise a throwable` | The test **can fail**. A weak rule is caught. |
| **Green** | The real rule | `Tests run: 6, Failures: 0` | The rule catches the violation and accepts good code |

**Why "red for the right reason" matters:** if a test has never been red, you don't know
whether it can detect anything. Red 2 is the important one: it showed our test fails when the
rule is wrong, not just when the code doesn't compile.

> Interview line: "I always watch a new test fail first, ideally for the right reason, an
> assertion failure rather than only a compile error. Otherwise I can't trust it when it's green."

---

## 6. The 4 tests in `ModuleRulesTest`, explained

Every test follows **Arrange → Act → Assert** (AAA) [MUST]:
- **Arrange:** load the classes and build the rule
- **Act:** run the rule (`check`)
- **Assert:** expect a failure or a pass

**Naming [MUST]:** `should_<expected>_when_<situation>`. The name alone tells you what broke
when it goes red.

### Test 1: a bad fixture must fail [MUST]

```java
@Test
void should_fail_when_moduleAccessesAnotherModulesInternalPackage() {
  // Arrange: load compiled fixture classes + rule with the fixture as root
  JavaClasses classes = new ClassFileImporter().importPackages(FIXTURES + ".internalaccess");
  ModuleRules rules = new ModuleRules(FIXTURES + ".internalaccess");

  // Act + Assert: checking must throw, and name both classes
  assertThatThrownBy(() -> rules.internalPackagesAreModulePrivate().check(classes))
      .isInstanceOf(AssertionError.class)
      .hasMessageContaining("OrderService")
      .hasMessageContaining("PaymentRepository");
}
```

Line by line:
- `ClassFileImporter().importPackages(...)`: ArchUnit loads all compiled classes in that
  package (and sub-packages) into a `JavaClasses` object.
- `rule.check(classes)`: runs the rule. **If there's a violation, it throws `AssertionError`.**
  If not, it does nothing.
- `assertThatThrownBy(() -> ...)`: "running this lambda **must** throw." The `() ->` is a
  lambda: we hand AssertJ the code to run, so AssertJ can catch the exception itself.
- `.hasMessageContaining(...)`: checks it failed for the **right reason**, naming the actual
  offending classes. Without this, any random exception would make the test pass.

### Test 2: the `moduleOf` helper [MUST: you wrote this]

```java
assertThat(rules.moduleOf("com.ticketing.booking")).isEqualTo("booking");
assertThat(rules.moduleOf("com.ticketing.booking.internal")).isEqualTo("booking");
assertThat(rules.moduleOf("com.ticketing.payments.internal.db")).isEqualTo("payments");
assertThat(rules.moduleOf("com.ticketing")).isEqualTo("");
assertThat(rules.moduleOf("org.springframework.boot")).isEqualTo("org.springframework.boot");
```

This is a plain **unit test**: input → expected output, no ArchUnit. Each line covers one
**case**. Choosing the cases is the real skill:

| Input | Case | Why it's tested |
| --- | --- | --- |
| `com.ticketing.booking` | Normal module | The happy path |
| `...booking.internal` | Sub-package | Must still be `booking`, not `booking.internal` |
| `...payments.internal.db` | Deep sub-package | Only the **first** segment counts |
| `com.ticketing` | The root itself | **Edge case**: no segment below the root |
| `org.springframework.boot` | Outside our code | **Edge case**: a library is never "our module" |

> Remember: test the happy path **and** the edges (empty, root, outside, deep nesting).
> Bugs live at the edges.

### Test 3: a good fixture must pass [MUST]

```java
assertThatCode(() -> {
      rules.internalPackagesAreModulePrivate().check(classes);
      rules.modulesAreFreeOfCycles().check(classes);
    })
    .doesNotThrowAnyException();
```

**Why this test is essential:** tests 1 and 4 only prove the rule **says no**. A rule that
says no to *everything* would pass them. This test proves the rule **says yes** to legal code:
- `orders` → `payments.PaymentFacade` (another module's public API) ✔
- `payments.internal.DefaultPaymentFacade` → `payments.internal.PaymentRepository` (same module) ✔

> Remember: a good test suite proves both directions. **Bad input is rejected AND good input
> is accepted.** Otherwise you get false positives that block real work.

### Test 4: a cycle must fail [UNDERSTAND]

```java
assertThatThrownBy(() -> rules.modulesAreFreeOfCycles().check(classes))
    .isInstanceOf(AssertionError.class)
    .hasMessageContaining("Cycle detected");
```

The fixture has `orders.OrderService` → `payments.PaymentService` → `orders.OrderService`.
The cycle rule must catch it.

### AssertJ cheat sheet [MUST]

| You want to say | Write |
| --- | --- |
| "x equals y" | `assertThat(x).isEqualTo(y)` |
| "this code must throw" | `assertThatThrownBy(() -> code).isInstanceOf(...)` |
| "...with this text" | `.hasMessageContaining("...")` |
| "this code must NOT throw" | `assertThatCode(() -> code).doesNotThrowAnyException()` |

---

## 7. `ModuleBoundaryTest`: guarding the real code [MUST]

```java
@AnalyzeClasses(packages = "com.ticketing", importOptions = ImportOption.DoNotIncludeTests.class)
class ModuleBoundaryTest {
  private static final ModuleRules RULES = new ModuleRules("com.ticketing");

  @ArchTest static final ArchRule internal_packages_are_module_private =
      RULES.internalPackagesAreModulePrivate();

  @ArchTest static final ArchRule modules_are_free_of_cycles = RULES.modulesAreFreeOfCycles();
}
```

- `@AnalyzeClasses(packages = "com.ticketing")`: ArchUnit imports all classes under our root.
- **`DoNotIncludeTests`** [MUST]: skip `target/test-classes`. Without it, ArchUnit would
  also scan our **fixtures**, which are *deliberately* bad, and the build would always fail.
- `@ArchTest` fields: each rule becomes one test (that's the 2 in "Tests run: 2"). There are no
  test methods; ArchUnit's JUnit integration runs the fields.

**Proof it works: Drill 1** (2026-12-01). You added `booking.BookingService` using
`payments.internal.PaymentGateway`:

```
ModuleRulesTest: Tests run: 4, Failures: 0          ← fixtures unaffected
ModuleBoundaryTest.internal_packages_are_module_private <<< FAILURE!
...was violated (3 times):
Constructor <BookingService.<init>()> calls constructor <PaymentGateway.<init>()> (BookingService.java:6)
Field <BookingService.gateway> has type <PaymentGateway> (BookingService.java:0)
Method <BookingService.book()> calls method <PaymentGateway.charge()> (BookingService.java:9)
```

- It **compiled** (Java allowed it), but the **test** stopped it. That's the whole point.
- One import gave **3 violations**, one per kind of use: constructor call, field type and method
  call. The message names the class, the member and the line, so it's easy to fix.

---

## 8. Two settings worth knowing [UNDERSTAND]

### `allowEmptyShould(true)`
By default ArchUnit **fails** a rule that matches no classes ("the rule checked nothing, so
it's probably misconfigured"). Today our real code has **no** `.internal` packages, so
without this setting the build would fail on day one.

**The trade-off:** this setting re-opens the "always passes" hole from section 2. **That's
exactly why `ModuleRulesTest` exists.** The fixtures prove the rule is not empty or broken.

### `slices().matching(root + ".(*)..")`
"Group classes into **slices** by the first package segment below the root". For example,
everything under `com.ticketing.booking..` is the `booking` slice. Then `beFreeOfCycles()` checks
that no two slices depend on each other in a loop. You don't write this logic: ArchUnit
provides it.

---

## 9. The custom condition: how the rule actually decides [PLUMBING]

You don't need to write this from memory. Be able to describe it in one sentence:

> "For every class in an `.internal` package, look at **who uses it**. If the user's module
> differs from the internal class's module, report a violation."

```java
for (Dependency use : internalClass.getDirectDependenciesToSelf()) {   // everyone who uses me
  String callerModule = moduleOf(use.getOriginClass().getPackageName());
  if (!ownModule.equals(callerModule)) {                               // from another module?
    events.add(SimpleConditionEvent.violated(use, use.getDescription()));  // → violation
  }
}
```

- `getDirectDependenciesToSelf()` = incoming arrows: "who depends on this class".
- `moduleOf(...)` is **your** helper, which is why it had its own unit test (test 2).

---

## 10. Gotchas we hit [UNDERSTAND]

| Gotcha | What happens | Fix |
| --- | --- | --- |
| A rule matches nothing | Always green, proves nothing | Test the rule against fixtures |
| Fixtures scanned by the production test | Build always red | `ImportOption.DoNotIncludeTests` |
| Deleted a `.java`, old `.class` still in `target/` | ArchUnit still sees the old class | `./mvnw clean verify` |
| Test only checks "something was thrown" | Passes for the wrong reason | `.isInstanceOf(...)` + `.hasMessageContaining(...)` |
| Only testing that bad code fails | A rule that rejects everything passes | Also test that good code passes (test 3) |

---

## 11. What ArchUnit can NOT catch [MUST: a favourite interview follow-up]

- Two modules reading and writing the **same database table** (hidden coupling).
- **Reflection** or Spring wiring by name.
- **HTTP or Kafka** calls between modules.

We handle those later with design: one module owns each table, and other modules go through
its facade or through events.

---

## 12. Summary: what to remember

1. Java visibility can't protect `.internal` packages, so the boundary is enforced by a **test**.
2. **Two test classes:** one tests the **rule** (fixtures), and one applies the rule to the **real code**.
3. A rule that matches nothing always passes, so **test your tests**. Watch them go red first.
4. Test **both directions**: bad input is rejected and good input is accepted.
5. Assert the **reason** for a failure (`hasMessageContaining`), not just that something failed.
6. Unit tests should cover the **edges** (root, outside, deep nesting), not just the happy path.
7. **AAA** structure and `should_X_when_Y` names.
8. ArchUnit reads **bytecode**, so use `clean` after deleting files, and exclude test classes.

### 30-second interview answer

"We're a modular monolith, and Java can't stop one module from importing another module's
internal package, because those classes have to be public. So I wrote ArchUnit rules that fail
the build on cross-module internal access or module cycles. Since a rule that matches nothing
always passes, I tested the rules themselves with TDD against small fixture projects: one with a
violation, one compliant, and one with a cycle. The same rule objects then guard the production
code on every build."

---

## 13. Self-check (answer out loud, without looking)

1. Why can't we just make `PaymentRepository` package-private?
2. What's the difference between `ModuleRulesTest` and `ModuleBoundaryTest`?
3. Why would `ModuleBoundaryTest` alone be useless today?
4. Why does test 3 (compliant) exist, if tests 1 and 4 already show the rule works?
5. What does `DoNotIncludeTests` prevent?
6. Why did one bad import produce 3 violations?
7. Name one kind of coupling ArchUnit can't see.

<details><summary>Answers</summary>

1. Other packages in the *same* module (`payments`) need it, and package-private only allows
   the *same package*, not sub-packages or sibling packages.
2. The first tests the rule against fixtures with known answers; the second applies the rule to
   the real code.
3. There are no modules yet, so the rule matches nothing and always passes.
4. To prove the rule accepts legal code. A rule that rejects everything would pass 1 and 4.
5. It stops ArchUnit from scanning the deliberately bad fixtures, which would always fail the build.
6. ArchUnit reports each use separately: the constructor call, the field type and the method call.
7. A shared database table (also reflection, or HTTP and Kafka calls).

</details>
