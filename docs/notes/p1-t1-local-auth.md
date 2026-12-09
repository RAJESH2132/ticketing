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

## Q17. Check questions (1c): why hash refresh tokens; why revoke the whole family?

1. **Learner:** "Hash, so a database leak doesn't expose usable tokens." ✔ A refresh token is a
   password-equivalent for 7 days. With only `SHA-256(token)` stored, a leaked table (backup,
   SQL injection, curious admin) gives hashes that can't be sent to `/auth/refresh`.
   Why fast SHA-256 is enough here (but not for passwords): the token is 256 random bits, so
   there is nothing to guess; slow hashing only helps against guessable human passwords.
2. **Learner:** "Revoke the family because someone has a copy." ◐ Right trigger, missing the key
   reason. When an old token comes back, the server **cannot tell who is who**: the thief may
   have refreshed first and now holds the **newest** token, and the real user is the one
   presenting the old one. Rejecting only that request would leave the thief logged in with a
   valid descendant. Revoking the whole family kills every token from that login, so **both**
   must log in again, and only the real user knows the password.

## Q18. Indexes and constraints: the two lines in V3, and are primary keys indexed automatically?

**Learner:** "Give notes on the CREATE INDEX line and the CONSTRAINT line. Is every primary key
indexed, or do we need to index it explicitly for fast lookups?"

### What an index is
A table is stored in no particular order. To find `WHERE token_hash = 'ab12…'` without help,
Postgres reads **every row** (a *sequential scan*): fine for 100 rows, slow for 10 million.

An **index** is a separate, sorted structure (a **B-tree** by default) that maps a column's
value to where the row lives, like the index at the back of a book: jump straight to the page
instead of reading the whole book. Lookup cost grows with log(n) instead of n: about 25 steps for
10 million rows instead of 10 million.

### A constraint vs an index
| | Constraint | Index |
| --- | --- | --- |
| What it is | a **rule** about the data | a **speed** structure |
| Example | `UNIQUE (token_hash)`: no two rows may share a hash | `CREATE INDEX ... (family_id)`: find a family fast |
| On a violation | the INSERT/UPDATE fails | nothing to violate (a plain index has no rule) |

They overlap: Postgres **enforces a UNIQUE constraint by building a unique index**. To check
"does this hash already exist?" on every insert, it needs a fast lookup anyway.

### The two lines in V3
```sql
CONSTRAINT uq_refresh_tokens_token_hash UNIQUE (token_hash)
```
- **Rule:** one row per token hash. Two rows with the same hash would make "which token is
  this?" ambiguous.
- **Speed for free:** the unique index behind it makes the per-refresh lookup
  `WHERE token_hash = ?` instant. That's why we don't add a separate index on `token_hash`.
- Written inside `CREATE TABLE`, so it's part of the table definition. Name: `uq_` +
  table + column, so the error message tells you exactly what was violated
  (that's how we caught `uq_users_email` in 1a).

```sql
CREATE INDEX ix_refresh_tokens_family_id ON refresh_tokens (family_id);
```
- **No rule**: many rows share a family (that's the point), so it can't be unique.
- **Speed only:** reuse detection runs
  `UPDATE refresh_tokens SET revoked_at = ... WHERE family_id = ?`. Without the index, every
  revocation scans the whole table.
- A separate statement, because a plain index isn't a constraint. Name: `ix_` + table + column.

### Are primary keys indexed automatically? Yes. Foreign keys? No.
| Declared as | Index created automatically in Postgres? |
| --- | --- |
| `PRIMARY KEY` | **Yes**: a unique index (e.g. `refresh_tokens_pkey`). Never add your own. |
| `UNIQUE (...)` | **Yes**: a unique index with the constraint's name |
| `REFERENCES other(id)` (foreign key) | **No.** A classic trap: MySQL/InnoDB does create one, Postgres does not |
| a plain column you filter on | No: add `CREATE INDEX` when a query needs it |

So `refresh_tokens.user_id` (a foreign key) has **no index**. It matters for two things:
1. queries by user, e.g. a future "log out on all devices" (`WHERE user_id = ?`);
2. deleting a user: Postgres must check that no `refresh_tokens` row still points to that user,
   and without an index that check scans the whole table.
The SPEC asks only for indexes on `token_hash` and `family_id`, and no query uses `user_id` yet,
so we don't add one now. Add it the day a query or a delete needs it, and prove it with `EXPLAIN`.

### Why not index every column?
Every index has to be updated on **every INSERT, UPDATE and DELETE**, and it takes disk and
memory. Index the columns your queries actually filter, join or sort on; nothing else.

### How to check an index is used
```sql
EXPLAIN SELECT * FROM refresh_tokens WHERE token_hash = 'abc';
-- "Index Scan using uq_refresh_tokens_token_hash"  → uses the index
-- "Seq Scan on refresh_tokens"                     → reads every row
```
(On a nearly empty table Postgres may choose a Seq Scan anyway, because reading 3 rows is
cheaper than using the index. Test with realistic data; the P1-T12 seed script makes 1 million rows.)

### Interview lines
- "Primary keys and unique constraints get an index automatically; foreign keys don't in Postgres.
  I index foreign keys that are used in joins, lookups or cascading deletes."
- "A constraint protects correctness, an index buys speed; a unique constraint gives both."
- "Every index slows down writes, so I add them for real query patterns and verify with EXPLAIN."

## Q19. `RefreshTokenRepository` explained, and when is `revokeFamily` called?

**Learner:** "I did not get the repository code. When is the revoke-family query called?"

### The whole file, line by line
```java
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
```
- An **interface with no implementation**: Spring Data writes the class for us at startup (as
  for `UserRepository`, Q7).
- `JpaRepository<RefreshToken, UUID>` = "a repository for the `RefreshToken` entity, whose id is
  a `UUID`". We get `save`, `findById`, `findAll`, `delete`, ... for free.

```java
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<RefreshToken> findByTokenHash(String tokenHash);
```
- **The method name is the query** (a *derived query*): `findBy` + `TokenHash` →
  `SELECT * FROM refresh_tokens WHERE token_hash = ?`. Spring reads the name and writes the SQL.
- `Optional<...>`: maybe a token, maybe none (unknown token → empty → 401).
- `@Lock(PESSIMISTIC_WRITE)` adds **`FOR UPDATE`** to that SELECT. Postgres then **locks the
  row** until the transaction ends (commit or rollback). Any other transaction that tries to lock
  the same row **waits**.
- "Pessimistic" = we assume a conflict will happen, so we lock first. (The opposite,
  *optimistic* locking with `@Version`, lets both run and fails one at the end; we used it on
  `User`.)

**Why the lock gives exactly one winner** (two tabs, same token, same moment):
```
time   Request A                                Request B
 1     SELECT ... FOR UPDATE  → gets the row     SELECT ... FOR UPDATE  → WAITS (row locked)
 2     unused? yes → mark replaced_by = new id    ...waiting...
 3     insert the new token, COMMIT → lock freed  ...
 4                                                gets the row, now with replaced_by filled in
 5                                                unused? NO → reuse → revokeFamily → 401
```
Without the lock, both would read "unused" at step 1, and both would rotate: two winners, and
reuse detection never fires.

```java
  @Modifying
  @Query("""
      UPDATE RefreshToken t SET t.revokedAt = :now
      WHERE t.familyId = :familyId AND t.revokedAt IS NULL""")
  int revokeFamily(UUID familyId, Instant now);
```
- `@Query` = write the query yourself instead of deriving it from the name (no method name can
  say "update"). The text is **JPQL**: it looks like SQL but uses the **class and field names**
  (`RefreshToken`, `familyId`, `revokedAt`), not the table and column names; Hibernate translates
  it to `UPDATE refresh_tokens SET revoked_at = ? WHERE family_id = ? AND revoked_at IS NULL`.
- `:now` and `:familyId` are **named parameters**, filled from the method parameters with the same
  names. (This works because Spring Boot compiles with `-parameters`, which keeps parameter
  names in the class file.)
- `@Modifying` tells Spring Data "this changes data, run it as an UPDATE, not as a SELECT".
  Without it Spring refuses to run the query.
- `AND t.revokedAt IS NULL`: don't overwrite the time on tokens that were already revoked, so
  `revoked_at` keeps the **first** revocation time (useful for investigations).
- Returns `int` = how many rows were updated (could be logged: "revoked 4 tokens of family X").
- **One statement for the whole family**, however many tokens it has, instead of loading every
  row into Java and saving each one.
- Advanced: a bulk UPDATE goes straight to the database and skips Hibernate's in-memory copies.
  An entity already loaded in the same transaction still shows `revokedAt = null` afterwards.
  We don't read it again after revoking, so it doesn't matter here; if you ever do, use
  `@Modifying(clearAutomatically = true)`.

### When is `revokeFamily` called?
Only from our own service code; a repository method never runs by itself. Two places:

| When | Where | Step |
| --- | --- | --- |
| **Reuse detected**: a refresh arrives with a token that is already used (`replaced_by` set) or already revoked | `RefreshTokenService.rotate(...)` | D2 (now) |
| **Logout**: the user logs out, so the whole login session (family) ends | logout service | 1d |

In the refresh flow:
```
POST /auth/refresh (cookie rt=...)
  → hash = sha256(cookie)
  → findByTokenHash(hash)  [row locked]
       empty            → 401
       NOT unused       → revokeFamily(familyId, now) → 401   ← HERE
       expired          → 401
       unused           → markReplacedBy(new id), save new token → 200
```
(Order fixed on 2026-12-08 to match the code: reuse is checked **before** expiry, so an old
stolen token that has also expired still triggers the family revocation.)

## Q20. D2: `RefreshTokenService` from zero (the big picture, then every line)

**Learner:** "Most of this refresh-token coding is new to me." (2026-12-08)

### 1. The big picture in plain words
Think of a **cinema wristband** and a **ticket stub**:
- The **access token** (JWT, 15 min) is the wristband: anyone can check it without asking the
  desk (the signature proves it), but it expires fast, so a stolen one is useful only briefly.
- The **refresh token** (7 days) is the stub you hand back at the desk to get a **new wristband**.
  The desk keeps a list, tears up the old stub and gives you a **new stub** every time. That is
  **rotation**.
- If someone shows a stub that was **already torn up**, the desk knows two people hold copies
  (you and a thief). It can't tell who is who, so it **cancels every stub from that visit**
  (the **family**) and both must log in again. That is **reuse detection**.

```
LOGIN      password ok → access token (JSON body) + refresh token R1 (cookie)   family F starts
REFRESH    R1 → ok → new access token + R2      (R1.replaced_by = R2)
REFRESH    R2 → ok → new access token + R3      (R2.replaced_by = R3)
THIEF      R1 again → R1 already used → REUSE → revoke R1, R2, R3 (all of F) → 401
YOU        R3 → revoked → 401 → log in again (new family G)
```

### 2. What is in the database vs what the user holds
| | User's browser (cookie `rt`) | Database (`refresh_tokens`) |
| --- | --- | --- |
| The token | **raw** value, 43 chars, e.g. `q3Jx...` | only `token_hash` = SHA-256 of it (64 hex chars) |
| If leaked | the attacker can refresh | useless: you can't turn a hash back into the token |

Same idea as passwords (Q2). Why SHA-256 and not bcrypt here? bcrypt is slow on purpose because
passwords are short and guessable. Our token is 256 random bits: nobody can guess it, so a fast
hash is enough, and a fast hash lets us **look the row up by hash** (`WHERE token_hash = ?`).
bcrypt adds a random salt, so the same token would give a different hash each time and we could
never find the row.

### 3. The class, piece by piece
```java
@Service
public class RefreshTokenService {
  private static final int TOKEN_BYTES = 32; // 256 bits
```
- `@Service`: Spring creates one instance at startup and can inject it into controllers.
- 32 bytes = 256 bits of randomness: guessing it is like guessing a private key. (Constant, not a
  magic number, so Checkstyle is happy and the meaning is named.)

```java
  private final RefreshTokenRepository tokens;
  private final SecurityProperties security;   // OUR class: com.ticketing.config
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();

  public RefreshTokenService(RefreshTokenRepository tokens, SecurityProperties security, Clock clock) { ... }
```
- **Constructor injection** (Q9): Spring sees 3 parameters, finds a bean for each and passes it in.
- `SecureRandom` is **not** a bean, so we create it ourselves. Rule: a constructor parameter
  must be something Spring has a bean for (the `String dummyHash` mistake in Q16).
- `Clock` instead of `Instant.now()`: tests can fix the time (`FixedClockTestConfig`).

```java
  public record Rotation(UUID userId, String refreshToken) {}
```
- A small result type (record, Q10) because `rotate` must return **two** things: who the user is
  (to build the new access token) and the new raw refresh token (for the cookie).
- Nested inside the service because nobody else needs it.

#### `issueForNewLogin` (called by login in D3)
```java
  @Transactional
  public String issueForNewLogin(UUID userId, String ip, String userAgent) {
    String raw = newRawToken();
    tokens.save(RefreshToken.issue(userId, UUID.randomUUID(), sha256Hex(raw),
        security.refreshTokenTtl(), ip, userAgent, clock));
    return raw;
  }
```
1. Make a random raw token.
2. Save a row with its **hash**, a **new family id** (`UUID.randomUUID()`: every login is a new
   family), expiry = now + 7 days, plus ip and user agent (for "your sessions" pages and
   investigations).
3. Return the **raw** token. This is the only moment it exists in plain form on the server; the
   controller puts it in the cookie and it is gone.

#### `rotate` (called by `POST /auth/refresh` in D3)
```java
  @Transactional
  public Rotation rotate(String rawToken, String ip, String userAgent) {
    RefreshToken current = tokens.findByTokenHash(sha256Hex(rawToken))
        .orElseThrow(InvalidRefreshTokenException::new);
```
- Hash what the cookie gave us and look for that hash. **Row is locked** (`FOR UPDATE`, Q19)
  until this transaction ends.
- No row → unknown or forged token → 401.

```java
    if (!current.isUnused()) {
      tokens.revokeFamily(current.getFamilyId(), Instant.now(clock));
      throw new InvalidRefreshTokenException();
    }
```
- `isUnused()` = not revoked and not replaced. If it **is** used, someone is replaying an old
  token → revoke the whole family → 401.
- Checked **before** expiry on purpose: an old stolen token is often also expired, and we still
  want the alarm to fire.
- ⚠ **Planned trap**: we write to the database and then throw, inside `@Transactional`. Keep this
  in mind for D3.

```java
    if (current.isExpired(clock)) {
      throw new InvalidRefreshTokenException();
    }
```
- Older than 7 days → 401, user logs in again. Not reuse, so nothing is revoked.

```java
    String newRaw = newRawToken();
    RefreshToken next = RefreshToken.issue(current.getUserId(), current.getFamilyId(),
        sha256Hex(newRaw), security.refreshTokenTtl(), ip, userAgent, clock);
    tokens.save(next);
    current.markReplacedBy(next.getId());
    return new Rotation(current.getUserId(), newRaw);
  }
```
- The successor gets the **same family id**, so one `revokeFamily` covers the whole chain.
- It gets a **fresh 7 days** (sliding session: an active user stays logged in).
- `markReplacedBy` only changes the Java object. No `save()` needed: `current` was loaded in this
  transaction, so Hibernate notices the change (**dirty checking**, Q4) and writes the UPDATE at
  commit.
- Return the user id + the new raw token.

#### The two helpers
```java
  private String newRawToken() {
    byte[] bytes = new byte[TOKEN_BYTES];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
```
- Fill 32 bytes with randomness from the operating system.
- Bytes are not text, so encode them. **Base64url** uses `A-Z a-z 0-9 - _` only, safe in cookies
  and URLs (normal Base64 has `+ /`). `withoutPadding()` drops the trailing `=`. 32 bytes → 43
  characters. Our test checks exactly this.

```java
  private static String sha256Hex(String value) {
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    return HexFormat.of().formatHex(digest);
  }
```
- `MessageDigest` = Java's built-in hashing. SHA-256 gives 32 bytes; `HexFormat` writes them as
  64 hex characters (`0-9a-f`), which is why the column is `varchar(64)`.
- The `try/catch NoSuchAlgorithmException` exists only because the method signature forces it;
  every Java runtime must ship SHA-256, so it never happens.
- `static`: it uses no fields.

### 4. `SecureRandom` vs `Random` (interview favourite)
| | `java.util.Random` | `java.security.SecureRandom` |
| --- | --- | --- |
| Source | a simple formula from a 48-bit seed | the operating system's cryptographic randomness |
| Predictable? | **yes**: a few outputs reveal the seed, then every future value | no |
| Use for | games, shuffling test data | tokens, keys, password-reset links, session ids |

### 5. The other D2 changes
- `InvalidRefreshTokenException`: an `ApiException` (Q3) with 401 / `UNAUTHENTICATED` /
  "Please log in again." **One message for every failure** (unknown, reused, expired): the client
  needs only "log in again", and an attacker learns nothing about which case hit.
- `SecurityProperties.refreshTokenTtl` + yml `refresh-token-ttl: 7d`. `@DurationMin(hours = 1)`:
  a typo like `7m` stops startup instead of logging everyone out every few minutes.

### 6. Mistakes found in review
| Mistake | Effect | Fix |
| --- | --- | --- |
| `import org.springframework.boot...SecurityProperties` (5th time this trap) | no `refreshTokenTtl()` → compile error | `com.ticketing.config.SecurityProperties` |
| No constructor | final fields never set → compile error | 3-parameter constructor |
| 6 imports missing (`Instant`, `Base64`, `HexFormat`, `MessageDigest`, `NoSuchAlgorithmException`, `StandardCharsets`) | compile error | added; Spotless sorts them |

### 7. Self-check (answer out loud)
1. Why can we store SHA-256 instead of bcrypt for refresh tokens, and why must we?
2. Why does a rotated token get the same family id but a new expiry?
3. Why is reuse checked before expiry?
4. Why is there no `save(current)` after `markReplacedBy`?
5. What would go wrong with `new Random()`?

## Q21. Why is the `RefreshCookie` record inside the body of `SecurityProperties`?

**Learner:** "Why is the refreshCookie record inside the body of SecurityProperties?" (2026-12-08)

- The YAML is nested, so the Java is nested. `refresh-cookie:` holds **three** values (`name`,
  `same-site`, `secure`), so it needs its own type; Spring binds the child keys into a
  `RefreshCookie` and passes it to the `SecurityProperties` constructor.
- Two different things, both needed:
  - `public record RefreshCookie(...) {}` in the **body** = the **type** (the shape).
  - `@NotNull @Valid RefreshCookie refreshCookie` in the **header** = the **component** (holds the
    value; `security.refreshCookie()` returns it). The first attempt had only the type, so the
    YAML had nowhere to bind and was silently ignored.
- Why nested and not a separate file: it only means something as part of the security settings;
  the name `SecurityProperties.RefreshCookie` says where it belongs. Flat fields
  (`refreshCookieName`, ...) would not match the SPEC YAML and give a 7-parameter constructor.
- Java facts: a record body may hold nested types, static fields and methods, but no extra
  instance fields. A nested record is automatically `static`. Outside the file: write
  `SecurityProperties.RefreshCookie`.
- `@Valid` makes the validator look **inside** the nested object; without it `@NotBlank name`
  would be ignored and a blank name would only fail at runtime.
- `boolean secure` has no `@NotNull`: a primitive can't be null; a missing key means `false`.

## Q22. D3: what changed in `login` (signature, `ip`, `userAgent`, the three new lines)

**Learner:** "In 2.3 I did not understand points 2, 3 and 4." (2026-12-08)

- `@Transactional(readOnly = true)` → `@Transactional`: login now **writes** a refresh token. The
  INSERT in `RefreshTokenService` joins the outer transaction, and a read-only one makes Postgres
  refuse: "cannot execute INSERT in a read-only transaction".
- Return type `String` → `IssuedTokens`: a method returns one thing, so two tokens go in a record.
- New parameters `ip`, `userAgent`: stored with the token (columns in V3) for a future "your
  sessions" page and for investigating a reuse alarm. Only the controller sees the HTTP request,
  so it reads them (`getRemoteAddr()`, the `User-Agent` header) and passes them in.
- The end of the method: create the access token, keep it in a variable, create the refresh token
  (`issueForNewLogin`, new family), return both.
- `refresh` uses `Optional.filter(u -> u.getStatus() == ACTIVE)`: a blocked or deleted user
  becomes "empty" → `orElseThrow` → 401. `u -> ...` is a lambda (a tiny inline function).

## Q23. D3 review: the controller, and a compile that lied

- `ResponseEntity<LoginResponse>` instead of `LoginResponse`: we need a header (`Set-Cookie`),
  and `ResponseEntity` = status + headers + body.
- `ResponseCookie` (Spring) builds the header; the old servlet `Cookie` can't set `SameSite`.
- `WebUtils.getCookie(request, name)` finds one cookie or returns `null` (→ 401).
- User agent cut to 255 characters: the column is `varchar(255)`; a longer one would be a 500.
- **The compile that lied:** after changing `LoginService`, `./mvnw compile` said exit 0 although
  `LoginController` still called the old method. Maven's incremental compile didn't recompile the
  unchanged controller and kept its old `.class`. `./mvnw clean compile` showed the real error.
  Rule: if a build passes when you expect it to fail, run `clean` (CI always starts clean).
- PowerShell splits `-Dsurefire.failIfNoSpecifiedTests=false` at the dot → "Unknown lifecycle
  phase". Quote every `-D...` argument in PowerShell.

## Q24. Break-it: why did the family survive? (`noRollbackFor`)

**Learner's answer:** "It rolls back the revoke; use noRollbackFor." Correct.

- `@Transactional` = all or nothing. When the method throws a RuntimeException, Spring **rolls
  back**, which undoes the `UPDATE` from `revokeFamily`. The 401 still went out, but the family
  stayed alive (tests: expected 401, was 200 at lines 142 and 177).
- Fix: `@Transactional(noRollbackFor = InvalidRefreshTokenException.class)`: "this exception is
  a normal answer, commit anyway". Safe for the other 401s (unknown, expired): they write nothing.
  Any other exception (DB error, bug) still rolls back.
- **Bonus (interview):** if `LoginService.refresh` were also `@Transactional`, `rotate` would
  **join** it. The inner proxy wouldn't mark rollback, but the exception travels on to the outer
  proxy, which uses the default rules and rolls back the whole (single) transaction. The
  **outermost** transaction decides. That is why `refresh` has none.
- Why not `REQUIRES_NEW` for the revoke: a second transaction on a second connection would wait
  for the row lock our first transaction holds, while the first waits for the second: deadlock.
- Drill 2 (by hand, curl): victim refresh 200, thief replay 401, victim again 401; the DB showed
  one family, the first token used, both revoked, only hashes. Evidence in the card, section 5b.
- Shell lesson: in bash `<user>` means "read input from a file named user"; placeholders in
  angle brackets must be replaced before running.

## Q25. Check questions (1d): why double-submit works; why logout can't kill the access token

1. **Learner:** "It cannot send the bearer token in a header and it cannot read cookies."
   **Correct core:** `evil.com` can make the browser *send* our cookies, but the same-origin
   policy stops it from *reading* them. To pass, it must copy the `XSRF-TOKEN` value into the
   `X-XSRF-TOKEN` header, and it never learns that value. It also can't add custom headers to a
   cross-site request without a CORS preflight, which we don't allow. (The Bearer token is not
   part of this check; that is why Bearer endpoints need no CSRF protection at all.)
2. **Learner:** "It expires in 15 min and can't be refreshed because the rt is revoked. For instant
   logout, deny-list the access token in a cache." **Correct.** Detail: store the `jti` in Redis
   with TTL = the token's remaining lifetime; every request checks it. Cost: the API is no longer
   fully stateless (one Redis lookup per call).

**Decision (2026-12-09):** a missing `Origin` on `/refresh` or `/logout` → 403 (strict). Browsers
always send it on POST; mobile gets a body-token path in Phase 6.

## Q26. A new row every 15 minutes: is that OK?

**Learner:** "Every 15 minutes we use the refresh token and add a new row. Is that OK?" (2026-12-09)

- Refreshes happen only while the app is open and needs a new access token (page load, or the 15
  minutes run out during use). A closed tab makes none.
- Size: ~32 rows per user per 8 active hours; 10,000 daily users ≈ 320,000 rows/day ≈ 2.2 million
  rows over the 7-day lifetime. Small for Postgres: both lookups are indexed (UNIQUE `token_hash`,
  index on `family_id`) and stay around a millisecond. Each refresh = 1 INSERT + 1 UPDATE.
- **Missing piece:** nothing deletes old rows yet, so the table would grow forever. Fix: a nightly
  job `DELETE FROM refresh_tokens WHERE expires_at < now() - interval '7 days'` (the extra week
  keeps evidence for investigations). With several app instances only one may run it →
  ShedLock, planned in **P2-T4**; the cleanup job goes there.
- Alternative: one row per family, overwrite the hash. Far fewer rows, but no chain history and
  reuse detection needs extra "previous hash" columns. One row per token is simpler (ADR-005).
- Interview line: "Rotation creates one row per refresh; fine for Postgres with indexed lookups,
  and a ShedLock-guarded nightly job deletes rows a week past expiry."

## Q27. Why `OriginCheckFilter` has no `@Component`; where the new YAML fields are used; the records

**Learner:** "Why does this new filter have a private class and no @Component, how and where are
the new YAML fields used, and the record thing we added?" (2026-12-09)

### Package-private, not private
No modifier = package-private: only classes in `com.ticketing.config` can use it. Only
`SecurityConfig` creates it, so keep it hidden (`public` = everyone, `private` = the class itself).

### Two filter chains
```
HTTP request
  ① SERVLET filter chain (Tomcat): every @Component filter is registered here automatically
       RequestIdFilter  @Component @Order(HIGHEST_PRECEDENCE) → first, for EVERY request
       Spring Security FilterChainProxy (one servlet filter containing ②)
          ② SECURITY filter chain (from SecurityConfig, fixed order)
               OriginCheckFilter  ← addFilterBefore(..., CsrfFilter.class)
               CsrfFilter → BearerTokenAuthenticationFilter → AuthorizationFilter
  Controller
```
- `RequestIdFilter` must run for all traffic, first → global servlet filter (`@Component`).
- `OriginCheckFilter` must run inside security, right before `CsrfFilter` → only
  `http.addFilterBefore(new OriginCheckFilter(...), CsrfFilter.class)` can put it there.
- With `@Component` it would ALSO be registered in ①, run before security, mark the request as
  "already filtered" (`OncePerRequestFilter`), and the copy in ② would be skipped. Spring couldn't
  even build it: its constructor needs a `RequestMatcher` and a `List`, which are not beans.
- Rule: security filter → `new` + `addFilterBefore/After`; filter for all traffic → `@Component`.

### YAML → record → constructor
`application.yml` (+ profile overrides) → Spring Boot binds `ticketing.security.*` to the
`SecurityProperties` record at startup (`refresh-token-ttl` → `refreshTokenTtl`) → `@Validated`
stops startup on bad values → the bean is passed to every constructor or `@Bean` method asking.

| YAML key | Component | Used in | For |
| --- | --- | --- | --- |
| `refresh-token-ttl: 7d` | `refreshTokenTtl()` | `RefreshTokenService` (issue, rotate); `LoginController.withRefreshCookie` | `expires_at`; cookie `Max-Age` |
| `refresh-cookie.name` | `refreshCookie().name()` | `LoginController.refreshCookie(...)`; `refresh`/`logout` (`WebUtils.getCookie`) | set and read the cookie |
| `refresh-cookie.same-site` | `refreshCookie().sameSite()` | `LoginController.refreshCookie(...)` | `SameSite=Strict` |
| `refresh-cookie.secure` (prod `true`) | `refreshCookie().secure()` | `LoginController.refreshCookie(...)` | `Secure` in prod |
| `cors-allowed-origins` | `corsAllowedOrigins()` | `SecurityConfig` → `OriginCheckFilter`; later CORS (P2-T5) | allowed `Origin` values |

Config, not constants: the values change per environment with the same jar (SPEC 4.1).
YAML trap seen: `cors-allowed-origins` indented 2 spaces landed under `ticketing:` instead of
`ticketing.security:`; indentation is the structure.

### The records
- `SecurityProperties` header = one component per YAML key; Java generates `security.x()` getters.
- `RefreshCookie` nested: `refresh-cookie:` holds 3 values (Q21); `@Valid` checks inside it.
- `List<String> corsAllowedOrigins`: YAML `- item` lines bind to a `List`; `@NotEmpty` = at least one.
- `IssuedTokens`, `Rotation`: a method returns one thing, so two values go in a small record.

## Q28. `OriginCheckFilter` close up: `final`, no `@Component`, how the YAML value arrives, how matching works

**Learner:** "Why is OriginCheckFilter final, why not @Component, how are the YAML values used and
how is it matched?" (2026-12-09)

- **`final`**: no class can extend it. It is a security check; a subclass could override
  `doFilterInternal` and weaken it. Not a bean, so Spring needs no proxy subclass either.
- **No `@Component`**: we create it with OUR values (`new OriginCheckFilter(matcher, origins)`;
  Spring wouldn't know what to pass) and it must sit at one exact spot inside Spring Security
  (`addFilterBefore(..., CsrfFilter.class)`). `@Component` would also register it as a general
  servlet filter outside security (see Q27). `RequestIdFilter` is the opposite case.
- **YAML → filter, once at startup**: `cors-allowed-origins` → `SecurityProperties.corsAllowedOrigins()`
  → passed into `SecurityConfig.securityFilterChain(http, security)` → `new OriginCheckFilter(...)`
  → stored in fields `protectedRequests` (which requests) and `allowedOrigins` (which origins).
  `Set.copyOf` = fast "is X in here?" and unchangeable at runtime.
- **Matching, two questions per request**:
  1. `protectedRequests.matches(request)`: `OrRequestMatcher` of two `PathPatternRequestMatcher`s,
     method + path. POST /refresh ✓, POST /logout ✓, POST /login ✗, GET /refresh ✗, GET /users/me ✗.
  2. `allowedOrigins.contains(origin)`: exact text. `http://localhost:5173` ✓;
     `https://evil.example` ✗; `http://localhost:5174` ✗ (port is part of the origin); missing ✗.
  No → `sendError(403)` + `return` (later filters and the controller never run). Otherwise
  `chain.doFilter(...)` → `CsrfFilter` → ... → controller.
- Proof: `should_return403AndNotRotate_when_originIsForeign` (after the 403 the same token still
  refreshes, so the controller never ran).

## Q29. `RequestIdFilter` vs `OriginCheckFilter` in plain words (the restaurant picture)

**Learner:** "What is the difference between the Origin filter and the RequestId filter? One has
@Component and the other doesn't." Understood with this picture (2026-12-09).

| | `RequestIdFilter` | `OriginCheckFilter` |
| --- | --- | --- |
| Who creates the object? | **Spring** (it sees `@Component`) | **We do**: `new OriginCheckFilter(...)` in `SecurityConfig` |
| Who decides where it runs? | Spring: a filter component runs for every request | **We do**: `addFilterBefore(..., CsrfFilter.class)` |
| Needs values to be built? | No (empty constructor) | Yes: a matcher + the origin list |
| Which requests? | **All** | Only POST `/refresh` and `/logout` |

- `RequestIdFilter` = the **doorman** at the front door: greets every guest, needs no
  instructions, so Spring can hire him by itself (`@Component`).
- `OriginCheckFilter` = the **guard of one VIP room**: needs instructions (which rooms, who may
  enter) and must stand at one exact spot (right before the next guard, `CsrfFilter`). So we hire
  him ourselves, hand him the instructions and place him there.
- `@Component` on the VIP guard would make Spring hire a second copy and post it at the front
  door, without instructions (it can't fill the constructor) and in the wrong place.

## Q30. Records and YAML by example: who fills the box, who reads it

**Learner:** "How are the records being used? Explain with an example." Clear with this (2026-12-09).

**A record is a box with labelled slots**, filled once when created, then only read.
`record IssuedTokens(String accessToken, String refreshToken) {}` makes Java write the private
final fields, the constructor, and the getters `accessToken()` / `refreshToken()` (+ equals,
hashCode, toString). A getter calculates nothing: it gives back what was put in.

**A box WE fill** (`IssuedTokens`):
```java
// LoginService.login: fill
return new IssuedTokens(access, refresh);
// LoginController: read
tokens.refreshToken()  // → into the rt cookie
tokens.accessToken()   // → into the JSON body
```
Why a box: `login` must return two values; a method returns one thing.

**A box SPRING fills from YAML** (`SecurityProperties`). At startup Spring Boot reads
`ticketing.security.*` and, once, does exactly this for us:
```java
new SecurityProperties(
    "http://localhost:8080", "ticketing-api",
    Duration.ofMinutes(15), Duration.ofDays(7),
    new SecurityProperties.RefreshCookie("rt", "Strict", false),
    List.of("http://localhost:5173"));
```
Keys match slots by name (`cors-allowed-origins` → `corsAllowedOrigins`). Spring keeps this one
box and passes it to every constructor or `@Bean` method that asks for a `SecurityProperties`.

**Reading it**: `security.corsAllowedOrigins()` does NOT read the YAML file; the file was read once
at startup. It just returns the slot, like `tokens.refreshToken()`. Same for
`security.refreshTokenTtl()` (7 days), `security.refreshCookie().name()` ("rt", a box inside a box),
`security.refreshCookie().secure()` (true in prod via `application-prod.yml`). Changing the YAML
needs a restart.

| Record | Who fills it | When | Who reads it |
| --- | --- | --- | --- |
| `IssuedTokens` | we, `LoginService.login` / `refresh` | every login/refresh | `LoginController` |
| `Rotation` | we, `RefreshTokenService.rotate` | every refresh | `LoginService.refresh` |
| `SecurityProperties` (+ `RefreshCookie`) | Spring Boot, from YAML | once, at startup | `SecurityConfig`, `LoginController`, `RefreshTokenService`, `TokenService`, `JwtKeyConfig` |

## Q31. P1-T1 quiz (2026-12-09): answers, feedback and model answers

1. **Learner:** "The rt token family is removed and you both get logged out because the thief got
   the rt." **Partial.** Rows are not removed but **revoked** (`revoked_at` set, kept as
   evidence); the reason is missing: the server can't tell who is the thief.
   **Model:** after my refresh my old token has `replaced_by` set. The thief sends it → a used token
   came back → a copy exists. The server can't tell who is who (the thief may even hold the newest
   token), so it revokes the whole family; thief 401, my next refresh 401, I log in again.
2. **Learner:** "Because of the exception that issue occurred; we told it to ignore that
   exception." **Partial.** The exception is not ignored (it still becomes the 401); only the
   transaction's reaction changes. Missing: why `LoginService.refresh` has no `@Transactional`.
   **Model:** RuntimeException → rollback → the `revokeFamily` UPDATE undone.
   `@Transactional(noRollbackFor = InvalidRefreshTokenException.class)` = commit anyway for this
   exception. If the caller were transactional, `rotate` would join it and the OUTER transaction
   (default rules) would roll back: the outermost transaction decides.
3. **Learner:** "Logout and refresh have that protection so that the attacker doesn't get the rt."
   **Not yet: reversed.** The attacker never gets the `rt` (HttpOnly; other sites can't read our
   cookies). The danger is making YOUR browser USE it: cookies are attached automatically.
   **Model:** `/refresh`, `/logout` are authenticated by a cookie, so a cross-site page can trigger
   them in your name. `/users/me` uses `Authorization: Bearer`, which no other site can make the
   browser add → nothing to forge. Layers: `OriginCheckFilter` (stopped drill B: valid CSRF pair,
   evil Origin) and `CsrfFilter` double-submit (stopped drill C: our Origin, no header).

All three → `docs/review-queue.md`.
