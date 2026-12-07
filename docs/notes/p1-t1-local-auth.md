# P1-T1 Local authentication and tokens: questions and answers

Every question asked during P1-T1, with the answer. Newest at the bottom.

## Q1. Check question: why a 15-minute access token but a multi-day refresh token?

**Learner:** "So the token expires fast; after 15 minutes it can't be used." ◐ Partly.

- The missing key reason: **a JWT can't be revoked.** Servers verify only the signature and
`exp`, with no database lookup, so they can't take a token back. **Expiry is the only
off-switch**, so it must be short.
- 7-day access token: a thief keeps access for 7 days, and logout, password change or banning
the user do nothing until it expires.
- 15 minutes + refresh token: the refresh token **is** checked in the database (revocable), so
logout or a ban takes effect within 15 minutes at most. Short-lived + revocable = the pair.

## Q2. Check question: why store only a hash of the refresh token and the password?

**Learner:** "The hash is salted, takes time to verify, and if the database leaks, attackers
can't find the originals." ◐ Right goal, two cases mixed up:

| | Password | Refresh token |
| --- | --- | --- |
| Chosen by | a human (guessable: `Summer2026!`) | the server: 256 random bits (unguessable) |
| Hash | **slow + salted** (bcrypt / Argon2id) | **fast SHA-256** |
| Why | slow = few guesses per second; salt = same password → different hashes, no precomputed tables | nothing to guess; and we must **look the token up by its hash** on every refresh, which a random salt would make impossible |

Common goal: a stolen database dump gives the attacker nothing they can use directly.

## Q3. Global exception handling: `ApiException` and `GlobalExceptionHandler` (to be written by the learner in part B)

### The problem they solve [MUST]

Every module will have errors that must become HTTP responses: email taken (identity), seat
unavailable (booking), payment failed (payment)... SPEC 7.1 demands that **all** of them look the
same, and are produced in **one** place:

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "This email is already registered.",
  "code": "EMAIL_TAKEN",
  "traceId": "7f3a9c1e-..."
}
```

That's **RFC 7807 ProblemDetail** (the standard JSON error format; Spring has a `ProblemDetail`
class for it) plus our fields: `code` (stable, for clients to switch on; the text may change),
`traceId` (our request ID from the MDC, so support can find the logs), and `errors[]` for
validation. **Never** stack traces or SQL (they leak internals to attackers).

### `ApiException` (abstract base class)

```java
public abstract class ApiException extends RuntimeException {
  private final HttpStatus status;   // e.g. 409
  private final String code;         // e.g. "EMAIL_TAKEN"
  protected ApiException(HttpStatus status, String code, String message) { ... }
}
```

- A module creates its own error by **extending** it, e.g. in identity:
`class EmailAlreadyRegisteredException extends ApiException { super(CONFLICT, "EMAIL_TAKEN", "...") }`.
The business code just `throw`s it; it never builds HTTP responses itself.
- `abstract`: you never throw a plain `ApiException`, always a specific one.
- `RuntimeException` (unchecked): no `throws` clauses everywhere, **and** Spring rolls back a
`@Transactional` method on runtime exceptions by default (checked exceptions don't roll back,
SPEC 7.8).

### `GlobalExceptionHandler` (`@RestControllerAdvice`)

- `@RestControllerAdvice`: a bean that **watches every controller**. When a controller (or the
service it calls) throws, Spring looks here for a matching `@ExceptionHandler` method.
- `@ExceptionHandler(ApiException.class)`: catches **every** subclass, so one method handles all
modules' business errors: status + code from the exception.
- `@ExceptionHandler(MethodArgumentNotValidException.class)`: thrown by Spring when an `@Valid`
request body fails validation (password too short, bad email) → 400 `VALIDATION_FAILED` with an
`errors` list: `[{"field":"password","message":"size must be between 12 and 72"}]`.
- Returning a `ProblemDetail` makes Spring write it as JSON with content type
`application/problem+json`.

### Why the package `com.ticketing.web` (not in a module, not in `.internal`)

- It's **cross-cutting**: every module needs it, it belongs to none. Like `com.ticketing.config`.
- `ApiException` **must be public and outside any** `.internal` **package**, because identity, booking
and payment all extend it. If it lived in `identity.internal`, booking extending it would break
the ArchUnit rule ("no access to another module's internals").
- **Dependency direction stays one-way:** modules → `web`, never `web` → modules. The handler
only knows the abstract `ApiException`, not `EmailAlreadyRegisteredException`. So there's no
cycle, and adding a new module's error needs **no change** to the handler (open/closed
principle).
- `GlobalExceptionHandler` itself is package-private: nobody calls it; Spring finds it by
scanning.

**Interview line:** "Business code throws specific exceptions that extend one `ApiException`
with an HTTP status and a stable code; a single `@RestControllerAdvice` turns them, and validation
errors, into RFC 7807 ProblemDetail with the code and a trace ID. Modules depend on that shared web
package, never the other way round."

## Q4. What is JPA? (and Hibernate, Spring Data JPA, `ddl-auto`, `open-in-view`)

### The problem: objects vs tables [MUST]

Java works with **objects** (`User` with fields); PostgreSQL stores **rows** in **tables**. Without
help you'd write the translation by hand for every class, with `JdbcTemplate`:

```java
jdbc.update("INSERT INTO users (id, email, display_name, ...) VALUES (?, ?, ?, ...)",
    user.getId(), user.getEmail(), user.getDisplayName(), ...);
User u = jdbc.queryForObject("SELECT * FROM users WHERE id = ?",
    (rs, n) -> new User(rs.getObject("id", UUID.class), rs.getString("email"), ...), id);
```

Repetitive and error-prone. An **ORM** (Object-Relational Mapper) does that translation for you.

### Three names, three layers [MUST]

```
your code ─► UserRepository (Spring Data JPA)  "give me findByEmail", no SQL written
                 │
             JPA (Jakarta Persistence)        the STANDARD: annotations (@Entity, @Id...) + EntityManager API
                 │
             Hibernate                        the IMPLEMENTATION: generates the SQL, tracks changes
                 │
             JDBC + HikariCP + Postgres driver   (from P0-T3: connections)
```

| Name | What it is | Analogy from earlier |
| --- | --- | --- |
| **JPA** | a **specification**: a set of interfaces and annotations (`jakarta.persistence.`*) | like SLF4J or JDBC: the standard API |
| **Hibernate** | the most used **implementation** of JPA (Spring Boot's default) | like Logback or the Postgres driver |
| **Spring Data JPA** | Spring's layer on top: you declare a **repository interface**, Spring writes the implementation | like `@ConfigurationProperties`: declare, Spring fills in |

`spring-boot-starter-data-jpa` brings all three, plus auto-configuration (reusing our DataSource).

### How it looks

```java
@Entity                          // "this class maps to a table"
@Table(name = "users")
class User {
  @Id UUID id;                   // primary key
  String email;                  // column "email" (names mapped automatically)
  ...
}

interface UserRepository extends JpaRepository<User, UUID> {
  boolean existsByEmail(String email);   // Spring derives the SQL from the METHOD NAME
}

userRepository.save(user);               // → INSERT
userRepository.findById(id);             // → SELECT ... WHERE id = ?
```

### The key idea: the persistence context [UNDERSTAND]

Inside a transaction, Hibernate keeps the entities it loaded in a **persistence context** (a
first-level cache) and remembers their original state. At commit it compares (**dirty
checking**) and writes an `UPDATE` for whatever changed, even if you never call `save()`:

```java
@Transactional
void rename(UUID id, String name) {
  User user = repository.findById(id).orElseThrow();
  user.rename(name);            // no save() needed: Hibernate sees the change at commit
}
```

Powerful, and a classic source of surprises ("why did this get saved?"). Later topics build on
it: lazy loading, the N+1 query problem (P1-T5), optimistic locking with `@Version` (P1-T7).

### Our two settings

- `spring.jpa.hibernate.ddl-auto: validate`: Hibernate could create or alter tables itself
(`create`, `update`). We forbid that: **Flyway owns the schema** (P0-T3). `validate` only checks
at startup that every entity matches its table; a mismatch (e.g. a misspelled column) **stops
startup**, which is fail-fast again.
- `spring.jpa.open-in-view: false`: by default Spring keeps the database session open for the
whole web request, so lazy data can be loaded even while the response is being written. It
hides N+1 problems and holds a database connection longer than needed. SPEC 7.8 turns it off:
all database work happens inside the service's transaction.

### When JPA vs plain SQL

JPA for normal business objects (create, load, change one thing). Plain SQL / `JdbcTemplate` for
reports, bulk updates, and some performance-critical queries. We'll use both, deliberately (e.g.
the conditional `UPDATE` in the concurrency ladder).

**Interview line:** "JPA is the Java standard for mapping objects to tables; Hibernate implements
it; Spring Data JPA generates repositories from interfaces. Flyway owns the schema, so Hibernate
only validates it, and open-in-view is off so database access stays inside service transactions."

## Q5. We already have SQL in the Flyway file. Why do we also need a JPA repository?

They do **different jobs**, at **different times**:

| | Flyway migration (`V2__users.sql`) | JPA repository (`UserRepository`) |
| --- | --- | --- |
| Kind of SQL | **DDL** (Data Definition): `CREATE TABLE`, `ALTER TABLE`, indexes, constraints | **DML** (Data Manipulation): `INSERT`, `SELECT`, `UPDATE`, `DELETE` |
| Works on | the **structure**: the empty table, its columns and rules | the **data**: the rows inside the table |
| Runs | **once per database**, at startup, then never again (recorded in `flyway_schema_history`) | **on every request**: each registration inserts a row, each login selects one |
| Written by | us, by hand, reviewed in a PR | Hibernate generates the SQL from the entity and method names |

**Analogy:** Flyway builds the **filing cabinet** (drawers, labels, "one folder per email"). JPA
**files and fetches the documents** in it, thousands of times a day. You build the cabinet once;
you use it constantly.

**In this task:**

- `V2__users.sql`: creates the empty `users` table with its columns and the unique-email rule.
Runs once when the app first starts against a database.
- `UserRepository`: when someone calls `POST /auth/register`, it runs
`SELECT ... WHERE email = ?` (does it exist?) and `INSERT INTO users ...` (save the new user).

**How they meet:** `ddl-auto: validate` makes Hibernate check at startup that the `User` entity
(fields, types) matches the table Flyway created. If someone renames a column in a migration but
not in the entity, the app refuses to start.

## Q6. What is `citext`, and what does `CREATE EXTENSION IF NOT EXISTS citext;` do?

### Postgres extensions

PostgreSQL ships with optional **add-on modules** called extensions: extra data types, functions
and index types that aren't switched on by default (e.g. `citext`, `pgcrypto`, `pg_trgm` for
fuzzy search, PostGIS for maps). They're already installed with Postgres (our `postgres:18.7`
image includes them); `CREATE EXTENSION` **switches one on for this database**.

| Part | Meaning |
| --- | --- |
| `CREATE EXTENSION citext` | enable the `citext` add-on in the current database (adds the `citext` type) |
| `IF NOT EXISTS` | do nothing if it's already enabled, instead of failing. Makes the statement safe to run on a database where someone already enabled it |
| `;` | end of statement |

### What `citext` is

**c**ase-**i**nsensitive **text**: a text type whose comparisons ignore upper/lower case.

```sql
SELECT 'Ana@X.com'::text   = 'ana@x.com';   -- false
SELECT 'Ana@X.com'::citext = 'ana@x.com';   -- true
```

- It **stores** what you gave it (`Ana@X.com` stays readable as typed), but **compares**
case-insensitively: in `WHERE email = ?`, in `UNIQUE`, in indexes.
- So `UNIQUE (email)` blocks `ana@x.com` when `Ana@X.com` exists: one account per email, whatever
the case. That's our 409 test.

### Why it matters for emails

Email addresses are case-insensitive in practice. Without it, `Ana@x.com` and `ana@x.com` could
become **two accounts**; one could even be registered by someone else to impersonate the first,
and a login with different capitals would say "unknown user".

### Alternatives (and why not)

- **Lower-case in Java before saving** (`email.toLowerCase()`): works, but every code path (and
every manual SQL query) must remember to do it; one forgotten place breaks the rule.
- **A unique index on** `lower(email)`: also correct, but every query must say `WHERE lower(email) = lower(?)` to use the index.
- `citext`: the rule lives in the column type itself, so the database enforces it for every
query automatically. Cost: needs the extension (allowed on all major managed Postgres services).

Our container's user created the database, so it's allowed to enable extensions. On a managed
database, extensions are typically enabled by the owner role, which runs the migrations.

## Q7. B1: the `User` entity and `UserRepository` (written by the learner), and the citext error

Status 2026-12-06: app starts; `Tests run: 39`, only the 6 register tests red (404: no
controller yet, expected).

### The entity, annotation by annotation [MUST]

| Code | Meaning |
| --- | --- |
| `@Entity` | this class is stored in the database; one object = one row |
| `@Table(name = "users")` | the table name (class singular, table plural: SPEC naming) |
| `@Id private UUID id;` | primary key; we set it ourselves in `register(...)` (UUID in app code, SPEC 0.6) |
| `@Column(columnDefinition = "citext")` | tells Hibernate the column's real SQL type (see below) |
| `@Enumerated(EnumType.STRING)` | store `"ACTIVE"`, not `0`; reordering the enum can't silently change data |
| `@Version private long version;` | optimistic locking: `UPDATE ... WHERE id = ? AND version = ?`, version + 1; a lost race throws instead of overwriting |
| `private Instant createdAt;` | maps to `timestamptz`; an exact moment in UTC |
| `protected User() {}` | JPA needs a no-arg constructor to create the object before filling it; `protected` keeps our code from using it |
| `public static User register(...)` | the **only** way to create a user: new id, `ACTIVE`, `Instant.now(clock)`. A *static factory method*: a named constructor that sets every rule at once |
| getters, no setters | other code can read but not change fields freely; later changes go through named methods (`lock()`, `rename(...)`) |
| `equals`/`hashCode` on `id` | two objects for the same row are equal; `hashCode` must use the same field as `equals` (Java's contract) |

Field names map to columns automatically: `passwordHash` → `password_hash`,
`displayName` → `display_name`, `createdAt` → `created_at` (Spring Boot's naming strategy).

### The repository [MUST]

```java
public interface UserRepository extends JpaRepository<User, UUID> {
  boolean existsByEmail(String email);
}
```

- An **interface only**: Spring Data generates the class at startup.
- `JpaRepository<User, UUID>`: entity type and id type; gives `save`, `findById`, `findAll`,
`count`, `delete`...
- **Derived queries:** the method name is parsed: `existsBy` + `Email` →
`SELECT ... WHERE email = ?` returning true/false. `findByEmail` would return `Optional<User>`.

### The error we hit: `validate` vs `citext` [UNDERSTAND]

```
Schema validation: wrong column type encountered in column [email] in table [users];
found [citext (Types#OTHER)], but expecting [varchar(255) (Types#VARCHAR)]
```

- Hibernate assumes `String` ↔ `varchar(255)`. Flyway made the column `citext`, a type Hibernate
doesn't know. `ddl-auto: validate` compared them at startup and **refused to start**, so every
full-app test failed with "Failed to load ApplicationContext".
- Fix: `@Column(columnDefinition = "citext")` tells Hibernate the real type. Reads and writes
still use a plain `String`; Postgres converts text ↔ citext automatically.
- **Reading the error:** "Failed to load ApplicationContext" is only the symptom. The cause is
in the `Caused by:` lines further up (the deepest one is the real reason). Search the log
for `Caused by`.

## Q8. Why write getters by hand instead of using Lombok? Decided or forgotten?

**Decided, by the SPEC.** Section 3 (tech stack): *"Lombok only for logging and builders; never on
JPA entities for equals/hashCode."* Section 7.8: *"No Lombok* `@Data` *on entities; equals and
hashCode based on id."* (We also write **no setters** on purpose: Q7.)

### What Lombok is

A library that **generates code at compile time** from annotations: `@Getter`, `@Setter`,
`@Data` (getters + setters + `equals` + `hashCode` + `toString` for **all** fields), `@Builder`,
`@Slf4j` (a logger field). Very common in Spring projects; interviewers often ask about it.

### Why `@Data` is dangerous on JPA entities [UNDERSTAND]

| What `@Data` generates | Problem on an entity |
| --- | --- |
| `equals`/`hashCode` over **all** fields | an entity's fields change (name, status, version) → its hash changes while it's inside a `HashSet` → the set can't find it any more. And before the id is set, two different new entities can look "equal". |
| `toString` over all fields | prints `passwordHash` into logs; with relationships (user → bookings → user) it loops forever (`StackOverflowError`) or triggers lazy loading (extra SQL) |
| setters for every field | anyone can change `id`, `status` or `version` directly, bypassing the business rules |

That's why the rule is: entities get hand-written `equals`/`hashCode` on `id` only, and only the
getters they need.

### Why we don't use Lombok at all yet

- **DTOs are Java** `record`**s** (since Java 16): constructor, accessors, `equals`, `hashCode`,
`toString` generated by the **compiler**, no library needed. That covers most of what `@Data`
was used for.
- **Entities** have few getters, written once (or generated by the IDE in seconds).
- Lombok is **build-time magic**: it needs an annotation processor and an IDE plugin, hides code
from readers, and has lagged behind new Java versions in the past.
- The SPEC still **allows** it for logging (`@Slf4j`) and builders (`@Builder`). We'll add it only
if a real need appears (e.g. a class with many optional fields), recorded as a decision.

**Interview line:** "I don't use Lombok `@Data` on JPA entities: generated equals/hashCode over
mutable fields breaks hash-based collections and identity, and generated toString can leak
secrets or trigger lazy loading. Entities get equals/hashCode on the id; DTOs are records."

## Q9. B2: `RegistrationService`, constructor injection, `@Transactional`, `PasswordEncoder`

Status 2026-12-06 (learner-written): app starts; `Tests run: 39, Failures: 5, Errors: 1` (only
the register tests: no controller yet).

```java
@Service
public class RegistrationService {
  private final UserRepository users;
  private final PasswordEncoder passwordEncoder;
  private final Clock clock;

  RegistrationService(UserRepository users, PasswordEncoder passwordEncoder, Clock clock) { ... }

  @Transactional
  public User register(String email, String rawPassword, String displayName) {
    if (users.existsByEmail(email)) throw new EmailAlreadyRegisteredException();
    String hash = passwordEncoder.encode(rawPassword);
    User user = User.register(email, hash, displayName, clock);
    return users.save(user);
  }
}
```

### The application layer [MUST]

Layers inside a module (SPEC 0.6): **api** (HTTP: controllers, DTOs) → **application** (use cases,
transactions) → **domain** (entities, rules) → **infra** (repositories). The service is one use
case: "register a user". It doesn't know about HTTP; the controller doesn't know about the
database.

### `@Service` and constructor injection [MUST]

- `@Service` = a Spring bean (same as `@Component`, but named for its role).
- **Constructor injection:** dependencies are constructor parameters; Spring finds a bean of each
type and passes it in. Fields are `final` (set once, never null), the class is easy to test
(`new RegistrationService(fakeRepo, encoder, Clock.fixed(...))`), and a missing bean fails at
startup. Preferred over `@Autowired` on fields.
- One constructor → no `@Autowired` needed.

### `@Transactional` [MUST]

- The whole method runs in **one** database transaction: commit at the end, or **roll back** if a
`RuntimeException` escapes (checked exceptions don't roll back by default, SPEC 7.8).
- It works through a **proxy**: Spring wraps the bean and starts/ends the transaction around the
call. Consequence (the *self-invocation trap*): calling a `@Transactional` method from another
method **of the same class** bypasses the proxy, so no transaction starts.
- **Two annotations with the same name:** `jakarta.transaction.Transactional` (JTA standard) and
`org.springframework.transaction.annotation.Transactional` (Spring). The IDE auto-imported the
Jakarta one; we use **Spring's**, which supports `readOnly`, `isolation`, `propagation`,
`timeout`, `rollbackFor`. The wrong one compiles and seems to work until you need those.

### `PasswordEncoder` + `PasswordConfig` [MUST]

- `PasswordEncoder` (Spring Security interface): `encode(raw)` → hash; `matches(raw, hash)` →
login check (step 1b).
- `@Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }`: the service
depends on the **interface**, the config picks the implementation, so switching to Argon2 is a
one-line change. Default bcrypt cost 10 (2^10 rounds), tuned by measurement in the drill.
- A bcrypt hash looks like `$2a$10$<22-char salt><31-char hash>`: algorithm, cost and salt are
stored **inside** the hash string, so `matches` needs nothing else.

### Known gap, handled later (B4)

`existsByEmail` then `save` is **check-then-act** (like ADR-003's seats): two simultaneous
registrations with the same email can both pass the check. The `uq_users_email` constraint makes
the second `INSERT` fail with a `DataIntegrityViolationException`, which must also become 409.

## Q10. Java records: what they are, why we use them for DTOs, how they're imported and used

### What a record is [MUST]

A **record** (Java 16+) is a class whose only job is to **carry data**. You list the fields once;
the **compiler** writes the rest.

```java
public record RegisterResponse(UUID id, String email, String displayName) {}
```

is the same as writing this class by hand (about 40 lines):

```java
public final class RegisterResponse {
  private final UUID id;
  private final String email;
  private final String displayName;

  public RegisterResponse(UUID id, String email, String displayName) {   // constructor
    this.id = id; this.email = email; this.displayName = displayName;
  }
  public UUID id() { return id; }                       // accessors: no "get" prefix
  public String email() { return email; }
  public String displayName() { return displayName; }
  public boolean equals(Object o) { ...compares all three fields... }
  public int hashCode() { ...from all three fields... }
  public String toString() { return "RegisterResponse[id=..., email=..., displayName=...]"; }
}
```

| Property | Meaning |
| --- | --- |
| **Immutable** | all fields are `private final`; no setters. Once created, it can't change. |
| **Accessors** | `response.email()`, not `getEmail()` |
| **Value equality** | two records with the same field values are `equals` (unlike entities, which compare by id) |
| `final` class | can't be extended |
| Body `{}` | usually empty; you *may* add methods or a compact constructor for checks |

### Where we use records in this project

| Record | Role |
| --- | --- |
| `BookingProperties` | typed settings, filled from YAML (P0-T3) |
| `RegisterRequest` | the JSON body coming **in** to `POST /register` |
| `RegisterResponse` | the JSON body going **out** |

### Why DTOs, and why records for them [MUST]

**DTO = Data Transfer Object:** a small class describing exactly the data crossing a boundary
(here: HTTP JSON). Why not just use the `User` entity in the controller?

1. **Security:** returning `User` would serialise `passwordHash` (and `version`, `status`) into

   the response. Accepting `User` as input would let a caller send `"status": "ACTIVE"` or an `id`
    (*mass assignment*, SPEC 7.4). A DTO contains **only** the allowed fields.
2. **Stable API:** the database can change (rename a column) without changing the JSON contract,

   and the reverse.
3. **Validation per use case:** registration needs `password` with 12-72 chars; a "change display

   name" request wouldn't. Each request DTO carries its own rules.

Records fit DTOs perfectly: data only, immutable (nobody changes a request halfway), short, and
`toString` helps debugging. **Never put secrets in a record's** `toString`: a request record with
a password prints it if logged, so we never log request objects.

### How records turn into JSON and back (Jackson) [UNDERSTAND]

Spring MVC uses **Jackson** (comes with `spring-boot-starter-webmvc`) to convert JSON:

- **In** (`@RequestBody RegisterRequest request`): Jackson reads
`{"email": "...", "password": "...", "displayName": "Ana"}`, matches JSON keys to the record's
**component names**, and calls the record's constructor. Unknown keys are ignored; missing ones
become `null` (which `@NotBlank` then rejects).
- **Out** (returning `RegisterResponse`): Jackson calls the accessors and writes
`{"id": "...", "email": "...", "displayName": "Ana"}`.

### How they're "imported" and used

- A record is a normal top-level type, so it's imported like any class:
`import com.ticketing.identity.internal.api.RegisterRequest;` (only needed from another
package; the controller is in the same package, so no import).
- Validation annotations go **on the components**: `@NotBlank @Email String email`. They come from
`jakarta.validation.constraints.*` and are checked when the controller parameter has `@Valid`.
- Create one with `new`: `new RegisterResponse(user.getId(), user.getEmail(), user.getDisplayName())`.
- Read one with accessors: `request.email()`, `request.password()`.

### Records vs entities (why `User` is NOT a record)

JPA entities need a no-arg constructor, changeable state (Hibernate fills and dirty-checks
fields), and identity by `id`. Records have none of these, so **entities stay classes**; records
are for data that just travels (DTOs, settings, events).

**Interview line:** "Controllers accept and return DTOs, not entities; I write them as Java
records: immutable, no boilerplate, validated with Bean Validation on the components, and
mapped to JSON by Jackson. That prevents leaking fields like the password hash and blocks mass
assignment."

## Q11. B3: the controller, and the tests that passed for the wrong reason

Status 2026-12-06 (learner-written controller + DTOs): `Tests run: 39, Failures: 1`. The only red
test is the 409 one, which gets **500**: `EmailAlreadyRegisteredException` reaches Spring with no
handler, so Spring answers "500 Internal Server Error" (fixed in B4).

**The wrong** `@RequestBody`**:** the IDE imported `io.swagger.v3.oas.annotations.parameters.RequestBody`
(Swagger: documentation only) instead of `org.springframework.web.bind.annotation.RequestBody`.
Spring never read the JSON, every field was `null`, `@Valid` returned 400 for **everything**:

- the 201 test got 400, the 409 test got 400, no user was saved;
- **the three 400 tests passed, for the wrong reason** (everything was null, not because the
password was short).

Lessons:

- A green test can be green for the wrong reason. That's why the suite also proves **good input
is accepted** (201) and asserts **codes**, not only statuses.
- Same-named classes: `@Transactional`, `@RequestBody`... For Spring web annotations the import
starts with `org.springframework.web.bind.annotation`; check auto-imports.

**Controller annotations:** `@RestController` (handles HTTP, returns JSON),
`@RequestMapping("/api/v1/auth")` (URL prefix), `@PostMapping("/register")` (method + path),
`@RequestBody` (read JSON into the parameter), `@Valid` (validate before the method runs; failure
→ 400 without calling it), `@ResponseStatus(HttpStatus.CREATED)` (201 instead of 200).

## Q12. B4: global exception handling, and why the 409 test still got 500

Status 2026-12-06 (learner-written `ApiException`, `GlobalExceptionHandler`, fixes):
`./mvnw verify` → `Tests run: 39, Failures: 0`, 0 Checkstyle violations, BUILD SUCCESS.

**The surprise:** with the handler in place, the 409 test still got **500**. Hypothesis: the
exception is never thrown. Experiment: read the log.

```
ERROR: duplicate key value violates unique constraint "uq_users_email"
Detail: Key (email)=(USER-E3A5...@EXAMPLE.COM) already exists.
```

1. Second registration, same email in CAPITALS: `existsByEmail` returned **false**.
2. So the service hashed and tried to `INSERT`; **the database** rejected it (`uq_users_email`).
3. `DataIntegrityViolationException` is not an `ApiException` → no handler → 500.

**Why the check said false:** `citext` compares case-insensitively only when **both sides are
citext**. JDBC sends the parameter as plain text, so `email = ?` became a case-sensitive text
comparison. The unique constraint works inside the database on citext values, so it still
caught the duplicate. **The database was the last line of defence** (ADR-003's idea).

**Fixes (learner):**

- `existsByEmailIgnoreCase(email)`: Spring Data generates `upper(email) = upper(?)`.
- `users.saveAndFlush(user)` inside `try`, catching `DataIntegrityViolationException` →
`EmailAlreadyRegisteredException`. Needed anyway: **two simultaneous registrations** can both
pass the check (check-then-act race), and the constraint decides.
- `saveAndFlush`, not `save`: `save` only queues the `INSERT`; Hibernate sends it at **commit**,
after the method returns, outside the `try`. `saveAndFlush` sends it immediately.

**Improvement for later:** catching every `DataIntegrityViolationException` as "email taken" is
broad; a stricter version checks that the violated constraint is `uq_users_email`.

### The pieces, summarised [MUST]

- `ApiException extends RuntimeException` (abstract; status + code): unchecked, and
`@Transactional` rolls back on it.
- `EmailAlreadyRegisteredException extends ApiException`: `409 CONFLICT`, `EMAIL_TAKEN`.
- `@RestControllerAdvice GlobalExceptionHandler`: `@ExceptionHandler(ApiException.class)` for
all business errors; `@ExceptionHandler(MethodArgumentNotValidException.class)` → 400
`VALIDATION_FAILED` with `errors[{field, message}]`; both return RFC 7807 `ProblemDetail` with
`code` and `traceId` (from the MDC `requestId`).

**Interview story:** "My duplicate-email check passed for a differently-cased email because
citext only applies when both sides are citext; the unique constraint caught it. I made the check
case-insensitive and translated the constraint violation to 409, because check-then-act can race
anyway. The database constraint is the real guarantee; the check is just the friendly path."

## Q13. Drill: bcrypt cost factor, measured

Results on this laptop (one hash after a warm-up): cost 10 = 55 ms, 11 = 108 ms, **12 = 232 ms**,
13 = 430 ms, 14 = 870 ms. Each +1 doubles the work (2^cost rounds).

- **Why slow helps:** an attacker with a stolen database must hash every guess. At cost 12, one
CPU core manages about 4 guesses per second per password; GPUs do far more, but every +1 halves
their speed too. Fast hashes like SHA-256 allow billions of guesses per second.
- **Why not maximum:** every login pays the cost on *our* server. At 870 ms (cost 14), a few dozen
login requests per second saturate the CPU: an easy denial-of-service. Rate limiting (Phase 2)
helps, but the cost must still fit the hardware.
- **Choice:** cost 12, in the usual 100-300 ms target. Measure again on the production server;
bcrypt hashes store their cost (`$2a$12$...`), so raising it later works: old hashes still
verify, and they can be re-hashed at the next successful login.
- **Benchmarking gotcha:** the first call is slower (the JVM is still compiling the code); always
warm up before measuring.

## Q14. Check questions (1b): what stops editing a JWT; why identical login errors?

1. **Learner:** "The signature stops anyone from changing the payload." ✔ Mechanism: the

   signature is computed over header + payload **with the private key**. Change one character of
    the payload and verification with the public key fails → 401. Re-signing needs the private
    key, which only the server has. (The payload is only Base64-encoded, so anyone can **read**
    it: never put secrets in a JWT.)
2. **Learner:** "They could find out whether the email exists and whether the password matches,

   and get in." ◐ The main risk is **account enumeration**: learning which emails have an
    account. That leaks privacy ("is X registered here?") and focuses attacks: credential stuffing
    (trying passwords leaked elsewhere) and phishing only on real customers.
   - Same status, same body, **and about the same time**: bcrypt takes ~230 ms, so an
   unknown-email path that answers in 5 ms would leak existence through **timing**. Fix: run a
   bcrypt check against a dummy hash when the email is unknown.

## Q15. C2: what is `JwtKeyConfig` and what does each line do?

**Learner:** "I could not understand this file and its code."

### The big picture: a wax seal

A JWT is a letter with a wax seal. The **private key** is the seal stamp: only our server has it
and uses it to **seal** (sign) tokens at login. The **public key** is a picture of the seal:
anyone can have it and use it to **check** a seal is real, but nobody can make new seals with it.

This file creates the stamp and the picture, then builds two Spring beans from them:

| Bean | Uses | Job | Who calls it |
| --- | --- | --- | --- |
| `RSAKey` | — | holds the key pair (private + public) plus its id (`kid`) | the two beans below |
| `JwtEncoder` | private key | **makes** and signs a token | our `TokenService` at login (C3) |
| `JwtDecoder` | public key | **checks** a token on every request | Spring Security's filter, automatically |

### Line by line

**Bean 1: the key pair (**`generatedRsaKey`**)**

```java
@Bean
@Profile("!prod")
```

- `@Bean`: "Spring, call this method once at startup and keep the result for anyone who needs it."
- `@Profile("!prod")`: only in profiles that are **not** prod (local, test, it). Prod must keep
the same key across restarts and across servers, so it reads the key from environment
variables instead (step C5). Here, a new key at every start is fine: old tokens just stop
working after a restart, which nobody cares about locally.

```java
KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
generator.initialize(2048);
KeyPair pair = generator.generateKeyPair();
```

- Plain Java (no Spring): create an RSA key pair. **2048 bits** is the minimum size considered
safe for RS256 today; smaller keys can be broken. Bigger (4096) is slower for little gain.

```java
return new RSAKey.Builder((RSAPublicKey) pair.getPublic())
    .privateKey((RSAPrivateKey) pair.getPrivate())
    .keyID(UUID.randomUUID().toString())
    .build();
```

- Wrap the Java key pair into Nimbus's `RSAKey` (Nimbus = the JWT library Spring Security uses
under the hood). The casts are needed because `getPublic()` returns the general `PublicKey` type.
- `.keyID(...)`: the `kid`. It is written into every token's header. Later, when we **rotate**
keys (new key, old one still valid for a while), the `kid` tells the checker *which* public key
to use. Interview line: "kid enables key rotation without breaking tokens already issued."

**Bean 2: the signer (**`jwtEncoder`**)**

```java
return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsaKey)));
```

Read inside out:

1. `new JWKSet(rsaKey)`: a **set** of keys (JWK = JSON Web Key). We have one; the format allows

   several, for rotation.
2. `new ImmutableJWKSet<>(...)`: a key **source** that never changes. The encoder asks the

   source "give me a key to sign with" and gets our private key.
3. `new NimbusJwtEncoder(...)`: the object our `TokenService` will call:

   `jwtEncoder.encode(claims)` → a signed token string `eyJ...`.

The parameter `RSAKey rsaKey` is **dependency injection**: Spring sees the method needs an
`RSAKey`, finds the bean from Bean 1 and passes it in. Same as constructor injection in services.

**Bean 3: the checker (**`jwtDecoder`**)**

```java
NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(rsaKey.toRSAPublicKey()).build();
```

- Verify signatures with **our public key**. It also accepts **only RS256**: a forged token with
`"alg":"none"` (no signature) or `"alg":"HS256"` is rejected. That is a famous real attack
("alg confusion"); we will prove it in step 1d.
- Note: the signature only proves "we made this". It does **not** prove the token is still valid
or meant for us. That is what the validators are for:

```java
OAuth2TokenValidator<Jwt> audience =
    new JwtClaimValidator<List<String>>(
        "aud", aud -> aud != null && aud.contains(security.audience()));
```

- A custom rule on the `aud` (audience) claim: "this token must be meant for `ticketing-api`".
`aud -> ...` is a lambda: a small function that gets the claim value and returns true/false.
- **Why:** in Phase 4 several services exist. A token issued for the payments service is
validly signed too, but it must not unlock this API.

```java
decoder.setJwtValidator(
    new DelegatingOAuth2TokenValidator<>(
        JwtValidators.createDefaultWithIssuer(security.issuer()),
        audience));
```

- `createDefaultWithIssuer(...)`: Spring's built-in rules: `exp` not passed (not expired, with
60 s clock skew allowed), `nbf` reached, and `iss` (issuer) equals `http://localhost:8080`
("made by us").
- `DelegatingOAuth2TokenValidator`: combines rules; **all** must pass, or → 401.
- `security.issuer()` / `security.audience()` come from the `SecurityProperties` record, which
reads `ticketing.security.*` from `application.yml`. Records generate accessor methods named
after the field (no `get` prefix).

### What happens on a request (the whole chain)

```
GET /api/v1/users/me   Authorization: Bearer eyJ...
  → Spring Security filter (from SecurityConfig: oauth2ResourceServer().jwt())
  → JwtDecoder.decode(token)
       1. split header.payload.signature
       2. alg must be RS256; check signature with public key      ✗ → 401
       3. validators: exp, iss, aud                                ✗ → 401
  → token OK → user is "authenticated" → controller runs
```

### Why we don't write this ourselves

Signing and checking JWTs by hand is easy to get subtly wrong (alg confusion, timing-unsafe
comparison, missing exp check). We **configure** a well-tested library instead of writing crypto.
Interview line: "never roll your own crypto; configure a vetted library and test the attacks."

### Interview questions this answers

- *Why RS256 instead of HS256?* HS256 uses one shared secret for signing **and** checking, so
every service that checks tokens could also forge them. RS256: only the auth server holds the
private key; others get the public key (via JWKS) and can only check.
- *What does the signature NOT protect?* Secrecy (the payload is readable) and freshness (an old
but signed token): that's what `exp` and short TTLs are for.
- *What is* `kid` *for?* Picking the right public key during key rotation.

## Q16. C3–C5: login, `/users/me`, prod keys and JWKS (what we built and the mistakes we hit)

### The request flow, end to end
```
POST /api/v1/auth/login {email, password}
  LoginController → LoginService.login
    findByEmailIgnoreCase → Optional<User>
    unknown email  → bcrypt check against dummyHash (same ~230 ms) → 401 UNAUTHENTICATED
    wrong password / no password / not ACTIVE                       → 401, same message
    OK → TokenService.issueAccessToken → JwtEncoder signs with the PRIVATE key
  ← 200 {"accessToken":"eyJ...","tokenType":"Bearer","expiresIn":900}

GET /api/v1/users/me   Authorization: Bearer eyJ...
  Spring Security filter → JwtDecoder (PUBLIC key; RS256 only; exp, iss, aud) ✗ → 401
  MeController(@AuthenticationPrincipal Jwt jwt) → jwt.getSubject() = user id → findById
  ← 200 {"id":..., "email":..., "displayName":...}
```

### Concepts worth an interview answer
- **Token claims** (`TokenService`): `sub` = user id, `iss` = who issued it, `aud` = who it is for,
  `iat`/`exp` = issued/expires (15 min, from the injected `Clock`), `jti` = unique token id (used
  later for revocation), `roles` = our own claim. The header carries `alg: RS256` and `kid`.
- **Same answer for every login failure**: one exception class, one message, same status (401) and
  the same time (dummy hash). Otherwise an attacker learns which emails have accounts.
- **401 vs 403**: 401 = "I don't know who you are" (no/bad credentials or token). 403 = "I know
  you, but you may not do this" (role missing). The HTTP name "Unauthorized" for 401 is historic.
- **`@Transactional(readOnly = true)`**: query-only method; Hibernate skips dirty checking, and it
  documents intent.
- **`Optional`**: a box with a value or nothing. `get()` on an empty box throws, so check
  `isEmpty()` first or use `orElseThrow(...)`.
- **Constructor parameters are beans**: Spring fills them from the context. A value you compute
  yourself (the dummy hash) goes in the constructor body, not the parameter list ("No qualifying
  bean of type String").
- **`findById` vs `getReferenceById`**: `findById` runs a SELECT now and returns an `Optional`;
  `getReferenceById` returns a lazy proxy with no query (good for setting a foreign key) and fails
  later with `EntityNotFoundException` if the row is missing.
- **`/users/me` instead of `/users/{id}`**: the id comes from the signed token, so a client cannot
  ask for someone else's data. Taking the id from the URL without a check is **IDOR** (Insecure
  Direct Object Reference), one of the most common API bugs.
- **Validation belongs on requests, not responses**: `@Valid` checks incoming data. `@NotBlank`
  on a response record does nothing (and is invalid on a `long`).
- **Prod keys from env vars**: a random key per start would log everyone out on restart, and two
  servers would each have their own key. Prod reads one fixed pair (`JWT_PRIVATE_KEY`,
  `JWT_PUBLIC_KEY`, PEM text) and `RequiredProdSecrets` refuses to start without them. The `kid`
  comes from the key's thumbprint, so every server agrees on it.
- **JWKS** (`/.well-known/jwks.json`): publishes the PUBLIC key so other services can verify our
  tokens. `rsaKey.toPublicJWK()` strips the private parts (`d`, `p`, `q`); publishing them would
  let anyone sign tokens. A test asserts they are absent.

### Mistakes we hit (and what they teach)
| Mistake | Symptom | Lesson |
| --- | --- | --- |
| Imported Boot's `SecurityProperties` (twice) and the JDK's `RSAKey` | compile error / no `toPublicJWK()` | Same class name in several packages: read every auto-import; ours start with `com.ticketing` |
| `HttpStatus.FORBIDDEN` for bad login | would be 403 | 401 for "who are you?", 403 for "not allowed" |
| No `throw` after the dummy-hash check | `found.get()` on empty → 500 | Every failure branch must stop the method |
| `String dummyHash` as constructor parameter | startup: no bean of type String | Constructor params come from Spring |
| Docker Desktop not running | `ContainerFetchException`, then `NoClassDefFound` in every IT class | A failing `static {}` block poisons the class for the whole run |
| `/users/me` gave 404 before C4 | — | 404 (not 401) proved the token passed security; security runs before routing |
| Prod JSON-log test used a non-web app | `No qualifying bean of type HttpSecurity` | Spring Security's web config needs a servlet app |
| `generator.initialize(2048)` | Checkstyle MagicNumber | Name your numbers: `RSA_KEY_BITS` |
| A comment in `TestRsaKeys` quoted the PEM private-key header | gitleaks blocked the commit (`private-key` rule) | The scanner matches the header text itself. Reword the comment; never weaken the scanner with an allowlist for convenience |
