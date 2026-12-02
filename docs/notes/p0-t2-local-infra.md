# P0-T2 Local infrastructure: questions and answers

Every question asked during P0-T2, with the answer. Newest at the bottom.

## Q1. Check question: the app runs on my laptop, Postgres in a container. `localhost` or `postgres`?

**Learner's answer:** `localhost`, because the port is mapped to my laptop. ✔ Correct.

**The full picture:** the hostname depends on **where the caller runs**.

| Caller runs... | Uses | Why |
| --- | --- | --- |
| On your laptop (`./mvnw spring-boot:run`, IDE, tests) | `localhost:5432` | `ports: "5432:5432"` publishes the container port on your laptop |
| Inside another container in the same Compose project | `postgres:5432` | Compose creates a network where each **service name** is a DNS name |

`localhost` *inside* a container means **that container itself**, not your laptop and not
Postgres. That's the classic mistake when the app moves into Docker (profile `docker`, later):
it must switch to `postgres`. SPEC section 4 does exactly that: the `docker` profile uses
"service-name hosts". The host change comes from **configuration**, never from code.

## Q2. Check question: Postgres is "Up" in `docker ps`, but the app can't connect. Running vs healthy?

**Learner's answer:** "running is it started and working, healthy is it is starting".
✘ **Mixed up.** It's the other way round.

| State | What it means | Who decides |
| --- | --- | --- |
| **running** ("Up") | The container's main **process has started**. Nothing more. | Docker: the process exists |
| **healthy** | Our **health check command passed**, so the service is really **ready to do its job** | Our `healthcheck:` in the Compose file |

Postgres takes a few seconds after starting to initialise (create the database, run init
scripts, replay its log after a crash). During that time it's **running but not ready**, so
connections are refused. That's when the app crashes.

The health check for Postgres is `pg_isready`, which asks "will you accept a connection now?".
The container's status then goes: `starting` → `healthy` (or `unhealthy` after N failed tries).

**Memory hook:** *running = the engine is on. Healthy = the car can actually drive.*

**Interview line:** "A container being up only means its process started. I define a health
check that proves the service can do its job, like `pg_isready` for Postgres, and make
dependants wait for `service_healthy`, not just `service_started`."

## Q3. What does `infra/compose/smoke-test.sh` do, line by line?

**In one sentence:** it starts the `core` stack, proves every service is *healthy* and has a
memory limit, proves Postgres data survives a restart, and then cleans up.

It's our "test first" for infrastructure. There's no JUnit here, because what we're testing is
**containers**, not Java code. A script that exits with code 0 (pass) or 1 (fail) is the
infrastructure equivalent of a test. CI (P0-T4) can run it, too.

**[PLUMBING]:** you don't need to write bash like this from memory. Be able to explain *what
each block checks and why*.

### Block 1: safety settings

```bash
set -euo pipefail
```
| Flag | Meaning | Why |
| --- | --- | --- |
| `-e` | Stop at the first command that fails | Never carry on after an error and print "PASS" by accident |
| `-u` | Using an undefined variable is an error | A typo like `$COMPOSE_FIEL` fails loudly instead of being empty |
| `-o pipefail` | A pipeline fails if *any* part fails | `echo ... \| psql` fails if psql fails, not only if echo fails |

These three are the standard first line of any serious bash script.

### Block 2: settings

```bash
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"     # repo root, from the script's own location
COMPOSE_FILE="$ROOT/infra/compose/docker-compose.yml"
ENV_FILE="$ROOT/.env"
[ -f "$ENV_FILE" ] || ENV_FILE="$ROOT/.env.example"
PROJECT="ticketing-smoke"
SERVICES=(postgres redis mailpit mock-oauth2)
TIMEOUT_SECONDS=120
```
- **`ROOT`**: `$0` is the script's path; going two folders up gives the repo root. So the
  script works **from any folder**, not only when you `cd` to the right place.
- **Env file fallback**: your machine has a `.env` with your passwords. CI has none (it's
  git-ignored), so it falls back to `.env.example`, whose placeholders are fine for a
  throwaway test.
- **`PROJECT="ticketing-smoke"`**: Compose names containers and volumes after the *project*.
  A separate project name means the test gets **its own volumes**, so it can never wipe your
  real dev database.
- **`SERVICES`**: the 4 service names your Compose file must use. This list is the
  **contract** between the test and your file.

### Block 3: helper functions

```bash
compose() { docker compose -p "$PROJECT" -f "$COMPOSE_FILE" --env-file "$ENV_FILE" --profile core "$@"; }
pass() { echo "PASS  $*"; }
fail() { echo "FAIL  $*" >&2; exit 1; }
cleanup() { compose down -v --remove-orphans >/dev/null 2>&1 || true; }
```
- **`compose`**: a shortcut, so every call uses the same project, file, env file and profile.
  `"$@"` passes on whatever comes after, e.g. `compose up -d`.
- **`fail`**: prints to the error output (`>&2`) and **exits with 1**. A non-zero exit code is
  how scripts and CI say "failed".
- **`cleanup`**: `down -v` removes the containers **and the volumes**. `|| true` means "never
  fail during cleanup".

### Block 4: `wait_until_healthy`, the heart of the test

```bash
status="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}no-healthcheck{{end}}' "$id")"
case "$status" in
  healthy)        pass ...; break ;;
  no-healthcheck) fail "... running is not the same as healthy" ;;
  unhealthy)      fail ... ;;
esac
```
- `docker inspect` reads the container's state. `.State.Health.Status` is `starting`,
  `healthy` or `unhealthy`, but **only if the container has a health check**.
- **No health check = immediate fail.** That's notes Q2 enforced by code: "Up" proves nothing.
- `starting` → sleep 2 seconds and ask again, until the **deadline** (`SECONDS` is a bash
  built-in that counts seconds since the script started). A test that can wait forever is a
  bad test, so there's always a timeout.

### Step 1: is the file valid?

```bash
[ -f "$COMPOSE_FILE" ] || fail "missing $COMPOSE_FILE"
compose config --quiet || fail "docker-compose.yml is not valid"
```
`docker compose config` parses the file and fills in the variables **without starting
anything**. It's the "compile" step for Compose: cheap, and it catches typos first.

### Step 2: start and wait

```bash
trap cleanup EXIT
cleanup
compose up -d
wait_until_healthy
```
- **`trap cleanup EXIT`**: "whenever this script exits, **even on a failure**, run cleanup".
  Without it, a failed run would leave containers behind, holding ports and RAM.
- The extra `cleanup` *before* `up` removes leftovers from an earlier run that was killed.
- `up -d` = start in the background (detached).

### Step 3: memory limits

```bash
limit="$(docker inspect -f '{{.HostConfig.Memory}}' ...)"
[ "$limit" -gt 0 ] || fail "$service has no memory limit"
```
`HostConfig.Memory` is the limit in bytes, and `0` means **unlimited**. The spec rule "every
container has a memory limit" becomes a check instead of a hope.

### Step 4: does data survive a restart?

```bash
psql() { compose exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -qtA -U "$POSTGRES_USER" -d "$POSTGRES_DB"'; }
echo "CREATE TABLE ...; INSERT INTO smoke_check VALUES ('$marker');" | psql
compose down          # no -v
compose up -d
wait_until_healthy
found="$(echo "SELECT count(*) ... WHERE marker = '$marker';" | psql)"
[ "$found" = "1" ] || fail "marker lost after restart: is Postgres data on a named volume?"
```
- **`compose exec -T postgres ...`** runs `psql` *inside* the Postgres container, so you don't
  need Postgres installed on your laptop. `-T` = no interactive terminal, because we pipe SQL in.
- **Single quotes around `'psql ... $POSTGRES_USER'`**: the variable is filled in *inside the
  container*, from the container's own environment, not by your laptop's shell.
- `-qtA` = quiet, tuples only, unaligned, so the output is just `1`, easy to compare.
- **A random marker** (`smoke-12345`) proves we read back *this run's* row, not something
  left over.
- **`down` without `-v`** removes the containers but keeps the volumes, the normal "restart"
  case. If Postgres stored data *inside* the container instead of on a named volume, the
  marker would be gone, and the test fails with a hint pointing straight at the cause.

### Exit code: the result

The script reaches `ALL CHECKS PASSED` and exits with 0 only if **every** check passed. Any
`fail` exits with 1 straight away. That's exactly how a CI step decides green or red.

### What to remember
1. An infrastructure test is a script that **exits 0 or 1**, and CI can run it too.
2. **Running ≠ healthy**: the test fails any service without a health check.
3. **Always a timeout** when waiting for something.
4. **`trap ... EXIT`** guarantees cleanup, even when a check fails.
5. **A separate project name** keeps test data apart from your dev data.
6. **Persistence test** = write, `down` (no `-v`), `up`, read the same unique value.

## Q4. `bash infra/compose/smoke-test.sh` in PowerShell fails with `WSL ... execvpe(/bin/bash) failed`. Why?

**Hypothesis → experiment → result** (the debugging rule from SPEC 0.3):
- `Get-Command bash -All` showed only `...\WindowsApps\bash.exe`. That's the **WSL launcher**,
  not Git Bash. It tries to run bash inside a Linux distro (WSL).
- `wsl -l -q` showed only `docker-desktop`: Docker Desktop's own tiny internal distro, which
  has **no `/bin/bash`**. Hence `No such file or directory`.
- Git Bash exists at `C:\Program Files\Git\bin\bash.exe`, but it isn't first on the PATH.

**Fix:** call Git Bash explicitly from PowerShell:
```powershell
& "C:\Program Files\Git\bin\bash.exe" infra/compose/smoke-test.sh
```
(`&` is PowerShell's "run this program" operator; it's needed because the path has spaces.)
Or open a **Git Bash** terminal in Cursor and run `bash infra/compose/smoke-test.sh`.

**Lesson:** on Windows, the same command name can point at different programs. When something
"can't be found", first check *which* program actually ran (`Get-Command` in PowerShell,
`command -v` or `which` in bash).

## Q5. How do I stop a container? (`stop` vs `down` vs `down -v`)

Run these from the repo root. Our `.env` sets `COMPOSE_FILE`, so no `-f` is needed.

| Command | Containers | Network | **Volumes (your data)** | Use when |
| --- | --- | --- | --- | --- |
| `docker compose stop` | stopped, **kept** | kept | kept | Pause for a while; `docker compose start` resumes |
| `docker compose stop postgres` | only that one stopped | kept | kept | Break-it drills ("stop Postgres and see what happens") |
| `docker compose --profile core down` | **removed** | removed | **kept** | Normal "shut it all down" at the end of the day |
| `docker compose --profile core down -v` | removed | removed | **DELETED** | You *want* an empty database. ⚠ No undo. |

- **`stop`** is like switching the machine off. **`down`** is like unplugging and removing it,
  but the hard disk (the volume) stays. **`down -v`** throws away the hard disk too.
- `down` needs `--profile core` because our services only exist in that profile. Without it,
  Compose doesn't "see" them and may leave them running.
- Start again with `docker compose --profile core up -d`. After `down`, Compose recreates the
  containers, and they find the same data on the volume (exactly what the smoke test proves).
- `docker stop <container-name>` (plain Docker, no "compose") also works for a single
  container, but the Compose commands keep you thinking in *services*.

**Check what's running:** `docker compose ps` (this project), or `docker ps` (everything).
**Check what data exists:** `docker volume ls` (ours is `ticketing_postgres_data`).

**Interview line:** "`down` removes containers but keeps named volumes; only `down -v` deletes
data. I treat `-v` like `DROP DATABASE`."

## Q6. P0-T2 quiz: learner's answers, grades and model answers (2026-12-02)

### Quiz Q1: health check and `start_period` / `interval` / `retries`. **Grade: good, two gaps**
Learner: "used to know health of a service; start period ignores failures before that time;
interval is the gap before checking again; retries is the number of times it checks when failed."
- ✔ start_period, interval and retries are right.
- Gap 1: *what* a health check is: **a command Docker runs inside the container; exit code 0 =
  pass, anything else = fail.** "Health" really means **readiness**: can it do its job now?
- Gap 2: `retries` counts **consecutive** failures. One success resets the count. And a success
  *during* `start_period` makes the container `healthy` straight away.

### Quiz Q2: `127.0.0.1`, `${VAR:?message}`, `.env`. **Grade: partial**
- ✔ `127.0.0.1`: nobody else on the network can reach the database.
- `${VAR:?message}`: half right. The missing part is the **why**: Compose **refuses to start**
  (fail fast). Without `:?`, a missing variable silently becomes an **empty string**, and
  Postgres starts with no password or database name, or fails later with a confusing error.
- `.env`: right that it holds secrets. Missing: it's **git-ignored**, so it's never committed;
  `.env.example` (committed) documents the names. Without that, the password ends up in git
  history forever, and a leaked secret must be rotated, not just deleted.
- The question asked "what would go wrong without each one"; answer that part explicitly.

### Quiz Q3: `down -v` then `up`, healthy but no data. **Grade: partial**
- ✔ `-v` deleted the volume, so don't use `-v` casually.
- Correction: it's a **named** volume, not an "external" one. In Compose, `external: true`
  means a volume created *outside* Compose, and `down -v` does **not** delete external volumes.
  That's actually one way to protect important data.
- Missing: **why `healthy` doesn't help.** `pg_isready` only asks "do you accept connections?".
  A brand-new, empty database accepts connections perfectly well, so it's healthy. **Health ≠
  data correctness.** A health check proves the service is up, not that your data is there.
- Missing: **protection.** Treat `down -v` like `DROP DATABASE`; take backups (`pg_dump`) of
  anything you care about; make the schema reproducible from migrations (Flyway, P0-T3), so an
  empty database is rebuilt automatically; optionally mark precious volumes `external: true`.
