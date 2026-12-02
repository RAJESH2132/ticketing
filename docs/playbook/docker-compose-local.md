# Docker Compose for Local Development

## 1. What and Why

- One command, `docker compose --profile core up -d`, starts Postgres, Redis, Mailpit and
mock-oauth2-server with the same versions on every machine and in CI, so nobody installs them
by hand.
- A container that is "running" only means its process has started. It is "healthy" only when
our health check passes (for Postgres: `pg_isready`). Anything that depends on a service waits
for `service_healthy`, not just "started", otherwise it crashes while the service is still
starting up.
- Data lives in named volumes, outside the container. `docker compose down` removes the
containers but keeps the data; `docker compose down -v` also deletes the volumes, which wipes
the database.
- Every container gets a memory limit, because this laptop has only about 4 GB free. Without
one, a single container can use all the RAM and slow down or crash everything else.
- Passwords live in `.env`, which git ignores. The committed `.env.example` lists only the
variable names with placeholder values, so a new developer knows what to set.

## 2. Minimal How

```
.env.example                       committed: variable names + placeholders, COMPOSE_FILE
.env                               git-ignored: your real values (copy of .env.example)
infra/compose/docker-compose.yml   the 4 core services
infra/compose/smoke-test.sh        the acceptance test (healthy, memory limits, persistence)
```

| Service | Image (pinned) | Laptop → container | Health check | Memory |
| --- | --- | --- | --- | --- |
| `postgres` | `postgres:18.7-alpine` | `127.0.0.1:5432 → 5432` | `pg_isready -U "$$POSTGRES_USER" -d "$$POSTGRES_DB"` | 512M |
| `redis` | `redis:8.12.0-alpine` | `127.0.0.1:6379 → 6379` | `redis-cli ping` | 128M |
| `mailpit` | `axllent/mailpit:v1.34.1` | `127.0.0.1:1025 → 1025` (SMTP), `127.0.0.1:8025 → 8025` (UI) | `/mailpit readyz` | 64M |
| `mock-oauth2` | `ghcr.io/navikt/mock-oauth2-server:7.0.2` | `127.0.0.1:8082 → 8080` | `wget -q --spider http://localhost:8080/default/.well-known/openid-configuration` | 256M |

The shape of one service:

```yaml
  postgres:
    image: postgres:18.7-alpine            # exact version
    profiles: [core]                       # starts only with --profile core
    environment:
      POSTGRES_PASSWORD: ${POSTGRES_PASSWORD:?set POSTGRES_PASSWORD in .env}  # fail fast
    ports:
      - "127.0.0.1:5432:5432"              # this machine only, not the Wi-Fi
    volumes:
      - postgres_data:/var/lib/postgresql  # Postgres 18+: NOT .../data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U \"$$POSTGRES_USER\" -d \"$$POSTGRES_DB\""]
      interval: 5s
      timeout: 3s
      retries: 10
      start_period: 10s
    deploy:
      resources:
        limits:
          memory: 512M
    restart: unless-stopped
```

- `name: ticketing` at the top fixes the project name, so containers are `ticketing-<service>-1`
and the volume is `ticketing_postgres_data`, no matter which folder you run from.
- `COMPOSE_FILE` in the root `.env` lets the SPEC command run from the repo root with no `-f`.
- `CMD` runs the program directly; `CMD-SHELL` starts a shell first, needed only for shell
features such as `$$VAR`. `$$` stops Compose from replacing the variable, so the container's
shell does it.
- Health check timing: failures during `start_period` don't count; after it, `retries` failures
in a row, `interval` apart, mark the container `unhealthy`.

## 3. How It Breaks

- **"Up" but not ready:** the app connects while Postgres is still initialising and crashes.
Without a health check, nothing tells you the difference (notes Q2).
- **Data in the wrong place:** no volume, or a volume at the wrong path, puts the database in a
throwaway layer. The next `down` + `up` starts empty. Postgres 18 at least refuses the old
`/var/lib/postgresql/data` path loudly (drill 1); having no volume at all fails silently.
- `down -v` **by habit:** wipes every named volume, so the database is gone with no undo.
- **Ports open to the network:** `5432:5432` without `127.0.0.1` listens on every interface,
so anyone on the same Wi-Fi can try to log in to Postgres with the default user.
- **Wrong container port:** the mapping points at a port nothing listens on. The container is
still "healthy", because the health check runs inside it, but you can't reach it.
- **No memory limit:** a JVM container sizes itself from the whole Docker VM (mock-oauth2 used
142 MB unlimited) and several of them starve the laptop.
- **Secrets committed:** a real password in `docker-compose.yml` or a committed `.env` lives in
git history forever.
- **Unpinned** `latest` **images:** the stack changes under you on the next pull (ADR-001).
- **Wrong** `bash` **on Windows:** PowerShell's `bash` is the WSL launcher, not Git Bash (notes Q4).

## 4. How To Handle

- Every service has a health check that proves **readiness** with a tool inside the image, and a
memory limit. The smoke test fails any service that has neither.
- Data lives on a **named volume** at the path the image documents; the smoke test writes a
marker, runs `down` + `up`, and reads it back.
- Every port binds to `127.0.0.1`.
- Required variables use `${VAR:?message}`; real values live only in the git-ignored `.env`.
- Images are pinned to exact versions and recorded in ADR-001.
- `down -v` is treated like `DROP DATABASE`: only when you want an empty database.
- When something is unhealthy: `docker compose ps`, then `docker compose logs <service>`, then
`docker inspect <container>` for the health-check output. Read before guessing.

## 5. How To Check

### 5a. Evidence (2026-12-02)

- Red first: `smoke-test.sh` before the Compose file existed → `FAIL  missing .../docker-compose.yml`.
- Contract caught by the test: the service was first named `mock-oauth2-server`; the smoke
test expects `mock-oauth2`. The learner renamed it.
- Green, `bash infra/compose/smoke-test.sh`:
  ```
  PASS  compose file is valid (env file: .env)
  PASS  postgres is healthy / redis is healthy / mailpit is healthy / mock-oauth2 is healthy
  PASS  postgres memory limit 512 MB / redis 128 MB / mailpit 64 MB / mock-oauth2 256 MB
  PASS  wrote marker smoke-20554
  PASS  (after down + up) all 4 healthy again
  PASS  data survived down + up
  ALL CHECKS PASSED
  ```
- Manual: Mailpit UI http://localhost:8025 → HTTP 200; mock-oauth2 discovery
http://localhost:8082/default/.well-known/openid-configuration →
`"issuer" : "http://localhost:8082/default"`.
- Verify (step 6, 2026-12-02, after the card and drills): `./mvnw -B -q verify` → exit 0
(BUILD SUCCESS; Java untouched, whole project still green); smoke test → `ALL CHECKS PASSED`, exit 0.

### 5b. Break-it drills (run by the learner, then record the output here)

1. **Old-tutorial volume path** `postgres_data:/var/lib/postgresql/data` (learner, 2026-12-02).

   Predicted: data lost after restart. **Actual: Postgres never became healthy.**

    Reproduced to read the logs (`docker run ... -v vol:/var/lib/postgresql/data postgres:18.7-alpine`):

    The Postgres 18 image **refuses to start** with a mount at the old path, so it fails loudly
    instead of silently storing data in an unnamed volume. Lesson: when a container is unhealthy,
    read `docker compose logs <service>` before guessing. The quiet data-loss version of this
    mistake is having **no** volume line at all (see drill 1b).
2. **Health check that can never pass** `redis-cli -p 6380 ping` (learner, 2026-12-02).
   ```
    PASS  postgres is healthy
    FAIL  redis is unhealthy; see: docker inspect fdb84b04...
   ```

    The container was *running* the whole time, but the health check failed `retries` times in a
    row after `start_period`, so Docker marked it `unhealthy`, and the test failed on exactly that
    service. Running ≠ healthy (notes Q2).
3. **Missing variable in** `.env` (learner, 2026-12-02): commented out one Postgres variable.
   ```
    docker compose config --quiet
    error while interpolating services.postgres.environment.POSTGRES_DB: required variable
    POSTGRES_DB is missing a value: set POSTGRES_DB in .env
   ```

    `${POSTGRES_DB:?set POSTGRES_DB in .env}` makes Compose refuse to start, with **our own
    message**, before any container exists. Without `:?`, the variable would silently be empty
    and Postgres would fail later with a less obvious error. Same idea as the enforcer: fail fast,
    say exactly what to fix.

### 5c. Commands

```
docker compose --profile core up -d      # start (or apply changes to) the core stack
docker compose ps                        # status: starting / healthy / unhealthy
docker compose logs -f postgres          # why is it unhealthy?
docker inspect ticketing-postgres-1 --format '{{json .State.Health}}'   # health-check output
docker compose config --quiet            # validate the file and the .env variables
docker compose stop | start              # pause / resume, keep everything
docker compose --profile core down       # remove containers, KEEP data
docker compose --profile core down -v    # remove containers AND data (no undo)
bash infra/compose/smoke-test.sh         # acceptance test (Git Bash on Windows, notes Q4)
```

## 6. Trade-offs

- **Compose vs installing Postgres/Redis on the laptop:** Compose gives identical, pinned
versions for everyone and a clean reset, at the cost of Docker Desktop's RAM (the Linux VM)
and a little I/O overhead on Windows.
- **Compose vs Testcontainers:** Compose is for running the app by hand and exploring
(Mailpit UI, psql). Tests will use Testcontainers (Phase 1), which starts throwaway containers
per test run, so tests never depend on your dev data. We use both, for different jobs.
- **Profiles (**`core`**, later** `async`**,** `obs`**):** one file, and you start only what the current
phase needs, which matters with about 4 GB free. The cost: every command needs
`--profile core`, and a service without a profile would start always.
- **Mocks (Mailpit, mock-oauth2-server) vs real services:** free, offline and repeatable, with
no accounts or cards (SPEC 0.3). But they don't behave exactly like Gmail or Google login, so
real-provider testing comes later behind the `real-oidc` profile.
- **Memory limits:** protect the laptop, but set too low a service gets OOM-killed. The SPEC
figures are starting points; measure with `docker stats` and adjust.
- **Health check on readiness, not just liveness:** `pg_isready` says Postgres accepts
connections, not that our schema exists. Schema checks belong to the app (Flyway, P0-T3).
- `127.0.0.1` **ports:** safer, but a phone or another machine on your network can't reach
the services; we'd open one deliberately when the mobile client needs it.

## 7. Interview Line

**30 seconds:** "All local dependencies (Postgres, Redis, Mailpit and a mock OAuth2 server) run
from one Compose file with one command, pinned to exact versions. Every container has a
readiness health check and a memory limit, data lives on named volumes, ports bind to localhost
only, and credentials come from a git-ignored .env, with required variables failing fast. A smoke
test proves all of that: everything becomes healthy, limits are set, and data survives a restart."

**3 minutes:** add (1) running vs healthy, and `start_period`, `interval` and `retries`; (2)
`down` vs `down -v`, and how the smoke test proves persistence with a random marker; (3) the
Postgres 18 drill: I expected silent data loss, the container refused to start, and the logs
explained the new data path, so read logs before guessing; (4) why the smoke test runs under its
own project name, so it can't touch dev data; (5) Compose for humans vs Testcontainers for tests;
(6) `127.0.0.1` port binding as a security default.
