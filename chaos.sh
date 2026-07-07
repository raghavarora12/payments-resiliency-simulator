#!/usr/bin/env bash
# chaos.sh - the demo's centerpiece (SPEC.md): forces/restores exactly one dependency at a time so
# a reviewer can watch each of the 7 resiliency patterns react in isolation. Every line is
# commented per SPEC.md's explicit requirement. Run from the repo root, alongside docker-compose.yml.
set -euo pipefail # fail fast on errors/unset vars/pipeline failures so a typo doesn't silently no-op
# --- Fixed endpoints/names (PLAN.md D2 ports, D14 container/service names) ---
AUTHORIZER_ADMIN_URL="http://localhost:${AUTHORIZER_MANAGEMENT_PORT:-9090}/admin/chaos" # payment-network-authorizer's chaos endpoint (D7); requires Phase 9 to publish this port to the host
CLEARING_ADMIN_URL="http://localhost:${CLEARING_MANAGEMENT_PORT:-9091}/admin/chaos" # network-clearing-processor's chaos endpoint (D7); requires Phase 9 to publish this port to the host
REGION_A_SERVICE="merchant-api-region-a" # docker-compose service name (D14) for region-a's merchant-api
KAFKA_SERVICE="kafka" # single shared broker hosting both region topics (D4, revised in Phase 9 / ADR-0011) - not two independent clusters, a memory-driven demo-scope reduction
DB_SERVICE="postgres" # single shared Postgres container (D13)
REDIS_SERVICE="redis" # single shared Redis instance (D15)
# usage: print the command list and exit 1; called for --help or a missing/unrecognized flag
usage() { # function definition - no chaos action, just help text
  echo "Usage: ./chaos.sh <flag>" # top-line usage summary
  echo "  --kill-region-a / --restore-region-a      stop/start merchant-api-region-a (multi-region failover)" # pattern: multi-region failover
  echo "  --fail-auth / --restore-auth              force/restore the authorizer's mock auth network (circuit breaker)" # pattern: circuit breaker
  echo "  --fail-clearing / --restore-clearing      force/restore the clearing processor's mock clearing network (retry/backoff)" # pattern: retry with backoff
  echo "  --fail-kafka / --restore-kafka            stop/start the shared Kafka broker (outbox/Kafka reliability)" # pattern: outbox reliability
  echo "  --fail-db / --restore-db                  stop/start the shared Postgres container (database reliability)" # pattern: database reliability
  echo "  --fail-redis / --restore-redis            stop/start Redis (idempotency-store reliability)" # pattern: idempotency-store reliability
  echo "(Idempotency itself needs no flag - replay the same Request-Id via load-test.sh, Phase 10.)" # 7th pattern, proven without chaos.sh
  exit 1 # non-zero exit so callers scripting around this notice a bad invocation
} # end usage
# service_status <name>: prints "running" or "stopped" for a docker compose service - used to show
# the before/after transition required on every docker-based flag below
service_status() { # function definition
  docker compose ps --status=running --services 2>/dev/null | grep -qx "$1" && echo running || echo stopped # -x matches the whole line so "kafka-region-a" can't fuzzy-match "kafka-region-ab"
} # end service_status
# admin_toggle <url>: POSTs to a service's chaos admin endpoint and prints its response body, which
# is already a one-line human-readable status message (see each ChaosEndpoint.toggle's return value)
admin_toggle() { # function definition
  curl -sf -X POST "$1" || echo "ERROR: could not reach $1 - is the service running?" # -f turns a non-2xx HTTP response into a curl failure, caught by the || fallback
  echo # trailing newline, since curl's own output has none
} # end admin_toggle
case "${1:-}" in # ${1:-} avoids an unbound-variable error under set -u when run with no arguments
--kill-region-a) # stop region-a's merchant-api container - real infra loss (D7), not an admin toggle
  before=$(service_status "$REGION_A_SERVICE") # capture state before the stop, for the status line
  docker compose stop "$REGION_A_SERVICE" >/dev/null # the actual chaos action
  after=$(service_status "$REGION_A_SERVICE") # capture state after the stop
  echo "region-a: $before -> $after" # SPEC.md's required one-line before/after status
  ;; # end --kill-region-a
--restore-region-a) # bring region-a's merchant-api container back
  before=$(service_status "$REGION_A_SERVICE") # capture state before the start
  docker compose start "$REGION_A_SERVICE" >/dev/null # the actual restore action
  after=$(service_status "$REGION_A_SERVICE") # capture state after the start
  echo "region-a: $before -> $after" # one-line status
  ;; # end --restore-region-a
--fail-auth) # flip the authorizer's mock-auth-network AtomicBoolean via its admin endpoint (D7)
  admin_toggle "$AUTHORIZER_ADMIN_URL/fail-auth" # response body is already the one-line status message
  ;; # end --fail-auth
--restore-auth) # flip the authorizer's mock-auth-network AtomicBoolean back off
  admin_toggle "$AUTHORIZER_ADMIN_URL/restore-auth" # response body is already the one-line status message
  ;; # end --restore-auth
--fail-clearing) # flip the clearing processor's mock-clearing-network AtomicBoolean (D7)
  admin_toggle "$CLEARING_ADMIN_URL/fail-clearing" # response body is already the one-line status message
  ;; # end --fail-clearing
--restore-clearing) # flip the clearing processor's mock-clearing-network AtomicBoolean back off
  admin_toggle "$CLEARING_ADMIN_URL/restore-clearing" # response body is already the one-line status message
  ;; # end --restore-clearing
--fail-kafka) # stop the shared Kafka broker - real infra loss; outbox backlog should grow, not block clients. Both region topics go down together (ADR-0011's demo-scope tradeoff)
  before=$(service_status "$KAFKA_SERVICE") # state before the stop
  docker compose stop "$KAFKA_SERVICE" >/dev/null # the actual chaos action
  after=$(service_status "$KAFKA_SERVICE") # state after the stop
  echo "kafka: $before -> $after" # one-line status
  ;; # end --fail-kafka
--restore-kafka) # bring the shared Kafka broker back
  before=$(service_status "$KAFKA_SERVICE") # state before the restore
  docker compose start "$KAFKA_SERVICE" >/dev/null # the actual restore action
  after=$(service_status "$KAFKA_SERVICE") # state after the restore
  echo "kafka: $before -> $after" # one-line status
  ;; # end --restore-kafka
--fail-db) # stop the shared Postgres container (D13) - authorizer_db and clearing_db both go unreachable at once
  before=$(service_status "$DB_SERVICE") # state before the stop
  docker compose stop "$DB_SERVICE" >/dev/null # the actual chaos action
  after=$(service_status "$DB_SERVICE") # state after the stop
  echo "postgres: $before -> $after" # one-line status
  ;; # end --fail-db
--restore-db) # bring Postgres back
  before=$(service_status "$DB_SERVICE") # state before the start
  docker compose start "$DB_SERVICE" >/dev/null # the actual restore action
  after=$(service_status "$DB_SERVICE") # state after the start
  echo "postgres: $before -> $after" # one-line status
  ;; # end --restore-db
--fail-redis) # stop Redis (D15) - merchant-api must fail closed (503), not skip the idempotency check
  before=$(service_status "$REDIS_SERVICE") # state before the stop
  docker compose stop "$REDIS_SERVICE" >/dev/null # the actual chaos action
  after=$(service_status "$REDIS_SERVICE") # state after the stop
  echo "redis: $before -> $after" # one-line status
  ;; # end --fail-redis
--restore-redis) # bring Redis back
  before=$(service_status "$REDIS_SERVICE") # state before the start
  docker compose start "$REDIS_SERVICE" >/dev/null # the actual restore action
  after=$(service_status "$REDIS_SERVICE") # state after the start
  echo "redis: $before -> $after" # one-line status
  ;; # end --restore-redis
--help) # explicit help request
  usage # print usage and exit
  ;; # end --help
*) # no argument, or an unrecognized one
  usage # print usage and exit
  ;; # end the fallback case
esac # end flag dispatch
