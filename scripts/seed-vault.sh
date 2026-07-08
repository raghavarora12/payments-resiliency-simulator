#!/bin/sh
# seed-vault.sh - writes each service's secrets into Vault KV v2 at secret/<spring.application.name>
# (Spring Cloud Vault's default per-application context, so no extra config is needed on the app
# side beyond spring.application.name already matching). Runs INSIDE the vault-seed one-shot
# container (docker-compose.yaml), which shares the hashicorp/vault image so the `vault` CLI is
# already present - no curl/jq dependency needed.
#
# Reuses the exact credential values scripts/seed-secrets.sh already generated into .env (passed in
# here as env vars by docker-compose.yaml) rather than generating a second, inconsistent set -
# PLAN.md Phase 12 requires every service to authenticate successfully on first boot against the
# SAME values Postgres/Redis/Kafka were actually configured with in Phase 9.
#
# Idempotent: `vault kv put` overwrites unconditionally, so re-running this (e.g. on every
# `make demo`) is always safe. No generated secret value is ever echoed to stdout/logs.
set -eu # fail fast; treat unset vars as errors rather than silently writing "username=\"\""

echo "seed-vault: writing per-service secrets into Vault KV (values not printed)"

# merchant-api: only needs Redis's password (D15) - it has no direct Postgres/Kafka access.
vault kv put secret/merchant-api \
  redis.password="$REDIS_PASSWORD"

# payment-network-authorizer: its own least-privilege Postgres role (D5/D13), the shared Kafka
# SASL_PLAIN client credential (D16), and a synthetic/illustrative mock-auth-network API key (D10)
# - the mock network is fully simulated in-process and never actually calls out anywhere, so this
# key documents the "real infra creds vs. illustrative mock creds" split rather than being consumed
# by any real HTTP call.
vault kv put secret/payment-network-authorizer \
  db.username="authorizer" \
  db.password="$POSTGRES_AUTHORIZER_PASSWORD" \
  kafka.sasl.username="$KAFKA_CLIENT_USERNAME" \
  kafka.sasl.password="$KAFKA_CLIENT_PASSWORD" \
  mock-auth-network.api-key="mock-auth-network-api-key-illustrative-only"

# network-clearing-processor: same shape as the authorizer above, its own Postgres role + the same
# shared Kafka client credential + its own synthetic mock-clearing-network placeholder.
vault kv put secret/network-clearing-processor \
  db.username="clearing" \
  db.password="$POSTGRES_CLEARING_PASSWORD" \
  kafka.sasl.username="$KAFKA_CLIENT_USERNAME" \
  kafka.sasl.password="$KAFKA_CLIENT_PASSWORD" \
  mock-clearing-network.api-key="mock-clearing-network-api-key-illustrative-only"

echo "seed-vault: done - secret/merchant-api, secret/payment-network-authorizer, secret/network-clearing-processor populated"
