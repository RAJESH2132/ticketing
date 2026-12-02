#!/usr/bin/env bash
# Smoke test for the local `core` stack (SPEC P0-T2 "Accept").
#
# Checks, in order:
#   1. the Compose file exists and is valid
#   2. every core service becomes HEALTHY (not just running) within the timeout
#   3. every core container has a memory limit (SPEC section 9 rule)
#   4. data written to Postgres survives `down` + `up` (named volume)
#
# Runs under its own project name, so it never touches your normal dev stack's data,
# and removes its containers and volumes at the end. Stop your dev stack first if it uses
# the same ports.
#
# Usage (from anywhere):  bash infra/compose/smoke-test.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
COMPOSE_FILE="$ROOT/infra/compose/docker-compose.yml"
ENV_FILE="$ROOT/.env"
[ -f "$ENV_FILE" ] || ENV_FILE="$ROOT/.env.example"   # CI has no .env: use the placeholders
PROJECT="ticketing-smoke"
SERVICES=(postgres redis mailpit mock-oauth2)
TIMEOUT_SECONDS=120

compose() {
  docker compose -p "$PROJECT" -f "$COMPOSE_FILE" --env-file "$ENV_FILE" --profile core "$@"
}
pass() { echo "PASS  $*"; }
fail() { echo "FAIL  $*" >&2; exit 1; }

cleanup() { compose down -v --remove-orphans >/dev/null 2>&1 || true; }

wait_until_healthy() {
  local deadline=$((SECONDS + TIMEOUT_SECONDS))
  for service in "${SERVICES[@]}"; do
    local id status
    id="$(compose ps -q "$service")"
    [ -n "$id" ] || fail "service '$service' has no container (is it in the core profile?)"
    while true; do
      status="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}no-healthcheck{{end}}' "$id")"
      case "$status" in
        healthy) pass "$service is healthy"; break ;;
        no-healthcheck) fail "$service has no healthcheck (running is not the same as healthy)" ;;
        unhealthy) fail "$service is unhealthy; see: docker inspect $id" ;;
      esac
      [ "$SECONDS" -lt "$deadline" ] || fail "$service not healthy after ${TIMEOUT_SECONDS}s (status: $status)"
      sleep 2
    done
  done
}

# 1. Compose file exists and is valid
[ -f "$COMPOSE_FILE" ] || fail "missing $COMPOSE_FILE"
[ -f "$ENV_FILE" ] || fail "missing .env and .env.example in $ROOT"
compose config --quiet || fail "docker-compose.yml is not valid"
pass "compose file is valid (env file: $(basename "$ENV_FILE"))"

trap cleanup EXIT
cleanup

# 2. Everything becomes healthy
compose up -d
wait_until_healthy

# 3. Every container has a memory limit
for service in "${SERVICES[@]}"; do
  limit="$(docker inspect -f '{{.HostConfig.Memory}}' "$(compose ps -q "$service")")"
  [ "$limit" -gt 0 ] || fail "$service has no memory limit"
  pass "$service memory limit $((limit / 1024 / 1024)) MB"
done

# 4. Data survives a restart
psql() { compose exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -qtA -U "$POSTGRES_USER" -d "$POSTGRES_DB"'; }
marker="smoke-$RANDOM"
echo "CREATE TABLE IF NOT EXISTS smoke_check (marker text); INSERT INTO smoke_check VALUES ('$marker');" | psql
pass "wrote marker $marker"

compose down          # no -v: containers go, volumes stay
compose up -d
wait_until_healthy

found="$(echo "SELECT count(*) FROM smoke_check WHERE marker = '$marker';" | psql)"
[ "$found" = "1" ] || fail "marker $marker lost after restart: is Postgres data on a named volume?"
pass "data survived down + up"

echo
echo "ALL CHECKS PASSED"
