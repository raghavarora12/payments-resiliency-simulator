#!/usr/bin/env bash
# happy-path-demo.sh - proves the baseline happy path through the real Docker Compose stack (no
# chaos involved): router -> merchant-api -> payment-network-authorizer -> outbox -> Kafka ->
# network-clearing-processor -> settlement. Intended as a quick, repeatable verification a reviewer
# (or CI) can run against a live `docker compose up` stack, and as the source data for the
# HTML "baseline happy path" report. Chaos-scenario recordings (Phase 13) build on top of this
# same script's request/response shape, not a separate mechanism.
set -euo pipefail

ROUTER_URL="${ROUTER_URL:-http://localhost:8080}"
CLEARING_URL="${CLEARING_URL:-http://localhost:8091}"
OUT_FILE="${1:-/tmp/happy-path-demo-result.json}" # where the structured result is written

log() { echo "[happy-path-demo] $*" >&2; } # progress goes to stderr, keeping stdout free for JSON if ever piped

log "checking router readiness..."
router_status=$(curl -s -o /dev/null -w "%{http_code}" "$ROUTER_URL/nginx-health")
if [ "$router_status" != "200" ]; then
  log "router not ready (got $router_status) - is the compose stack up?"
  exit 1
fi

# Retry with fresh Request-Ids until an APPROVED result lands (the mock auth network has a
# baseline 10% decline rate, application.yml) - a DECLINED result is terminal and never reaches
# Kafka, so it can't demonstrate the clearing half of the flow.
approved_response=""
for attempt in 1 2 3 4 5 6 7 8; do
  request_id=$(python3 -c "import uuid; print(uuid.uuid4())" 2>/dev/null || cat /proc/sys/kernel/random/uuid 2>/dev/null || echo "$(date +%s%N)")
  log "attempt $attempt: POST /payments (Request-Id=$request_id)"
  response=$(curl -s -X POST "$ROUTER_URL/payments" \
    -H "Content-Type: application/json" \
    -H "Request-Id: $request_id" \
    -d '{"amount":25.00,"cardToken":"tok_synthetic_4242"}')
  if echo "$response" | grep -q '"status":"APPROVED"'; then
    approved_response="$response"
    log "APPROVED on attempt $attempt"
    break
  fi
  log "attempt $attempt result: $(echo "$response" | grep -o '"status":"[A-Z]*"' || echo "$response")"
done

if [ -z "$approved_response" ]; then
  log "no APPROVED result after 8 attempts - aborting"
  exit 1
fi

payment_id=$(echo "$approved_response" | grep -o '"paymentId":"[^"]*"' | cut -d'"' -f4)
correlation_id=$(echo "$approved_response" | grep -o '"correlationId":"[^"]*"' | cut -d'"' -f4)

log "polling GET /settlements for requestId=$payment_id (outbox publish + Kafka consume is async)..."
settlement=""
for i in $(seq 1 15); do
  settlements=$(curl -s "$CLEARING_URL/settlements")
  if echo "$settlements" | grep -q "\"requestId\":\"$payment_id\""; then
    settlement="$settlements"
    log "settlement found after ${i}s"
    break
  fi
  sleep 1
done

if [ -z "$settlement" ]; then
  log "no settlement appeared within 15s - outbox/Kafka/clearing path may be unhealthy"
  exit 1
fi

# Emit a single JSON object with everything the HTML report needs - request, response, and the
# matching settlement record, so correlationId/requestId traceability is machine-checkable, not
# just eyeballed.
python3 - "$approved_response" "$settlement" "$payment_id" "$correlation_id" > "$OUT_FILE" <<'PYEOF'
import json, sys, datetime
approved_response, settlements_json, payment_id, correlation_id = sys.argv[1:5]
settlements = json.loads(settlements_json)
settlement = next(s for s in settlements if s["requestId"] == payment_id)
result = {
    "generatedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
    "paymentResponse": json.loads(approved_response),
    "settlement": settlement,
    "traceabilityConfirmed": settlement["correlationId"] == correlation_id,
}
print(json.dumps(result, indent=2))
PYEOF

log "wrote result to $OUT_FILE"
cat "$OUT_FILE"
