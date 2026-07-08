#!/usr/bin/env bash
# load-test.sh - generates POST /payments traffic through the router (SPEC.md/PLAN.md Phase 10).
# Default mode: a small burst proving basic throughput plus idempotent replay, then exits with a
# pass/fail summary. --duration/--rate mode: sustained low-rate traffic so a presenter can start
# this in one terminal, run chaos.sh commands in a second terminal, and watch pass/fail counts
# update live - a one-shot burst alone finishes too fast to overlap with a manually-triggered
# chaos command.
set -euo pipefail

ROUTER_URL="${ROUTER_URL:-http://localhost:8080}" # where the router is reachable from the host
BURST_COUNT="${BURST_COUNT:-30}" # default burst size, within SPEC's 20-50 request range
DURATION="" # seconds to run in duration mode - empty means "burst mode" (the default)
RATE="1" # requests/sec in duration mode, overridable via --rate

pass=0 # requests the system genuinely responded to (2xx/409/503/504 - see send_payment)
fail=0 # requests that got no response at all (connection failure) or an unexpected status

# usage: print the command list and exit 1; called for --help or an unrecognized argument
usage() {
  echo "Usage: ./load-test.sh [--duration SECONDS] [--rate REQUESTS_PER_SECOND]" # top-line summary
  echo "  (no args)                 burst mode: $BURST_COUNT requests + 1 idempotency repeat, then exit" # default mode
  echo "  --duration N [--rate R]   loop for N seconds at R req/s (default 1), live pass/fail counts" # sustained mode
  exit 1 # non-zero exit so callers scripting around this notice a bad invocation
} # end usage

# parse_args: consumes $@ from the caller's scope via "$@" below, sets DURATION/RATE
while [ $# -gt 0 ]; do # loop until all arguments are consumed
  case "$1" in # dispatch on the current argument
  --duration) # sustained-mode duration in seconds
    DURATION="$2" # capture the value
    shift 2 # consume both the flag and its value
    ;; # end --duration
  --rate) # sustained-mode requests-per-second override
    RATE="$2" # capture the value
    shift 2 # consume both the flag and its value
    ;; # end --rate
  --help) # explicit help request
    usage # print usage and exit
    ;; # end --help
  *) # any unrecognized argument
    echo "Unknown argument: $1" # tell the caller what was wrong
    usage # print usage and exit
    ;; # end the fallback case
  esac # end dispatch
done # end argument-parsing loop

# new_uuid: prints a random UUID v4 - python3 is the primary path (available on this project's
# supported dev machines), /proc/sys/kernel/random/uuid is a Linux-only fallback for minimal images
new_uuid() {
  python3 -c 'import uuid; print(uuid.uuid4())' 2>/dev/null || cat /proc/sys/kernel/random/uuid # fallback for a python3-less environment
} # end new_uuid

# send_payment <request_id>: POSTs one payment, sets LAST_STATUS/LAST_BODY, updates pass/fail
send_payment() {
  local request_id="$1" # the Request-Id header to send
  local tmp # temp file for the response body, since curl -w only gives us the status code inline
  tmp=$(mktemp) # create it
  LAST_STATUS=$(curl -s -o "$tmp" -w "%{http_code}" -X POST "$ROUTER_URL/payments" \
    -H "Content-Type: application/json" \
    -H "Request-Id: $request_id" \
    -d '{"amount":10.00,"cardToken":"tok_synthetic_4242"}' 2>/dev/null || echo "000") # "000" means curl itself couldn't connect
  LAST_BODY=$(cat "$tmp") # read the response body
  rm -f "$tmp" # clean up the temp file
  case "$LAST_STATUS" in # classify the outcome
  200 | 409 | 503 | 504) # a real HTTP response - including a chaos-induced 503/504, or a deliberate 409 idempotency conflict
    pass=$((pass + 1)) # the system responded, which is what "pass" means here (not "always APPROVED")
    ;; # end the pass case
  *) # anything else, including "000" (no connection at all)
    fail=$((fail + 1)) # the system did not respond as expected
    ;; # end the fail case
  esac # end classification
} # end send_payment

# run_burst: the default mode - a small burst plus one deliberate idempotency-key repeat
run_burst() {
  echo "load-test: burst mode - $BURST_COUNT requests through $ROUTER_URL, plus 1 idempotency repeat" # announce what's about to happen
  local first_request_id="" # captured from request #1, reused for the replay at the end
  local first_body="" # request #1's response body, compared against the replay's
  for i in $(seq 1 "$BURST_COUNT"); do # send BURST_COUNT fresh requests
    local rid # this iteration's Request-Id
    rid=$(new_uuid) # generate a fresh one
    send_payment "$rid" # fire it
    if [ "$i" -eq 1 ]; then # remember the very first request specifically
      first_request_id="$rid" # so we can replay its exact Request-Id later
      first_body="$LAST_BODY" # and compare the replay's body against this
    fi
  done # end the burst loop
  echo "load-test: replaying Request-Id from request #1 (same body) - expecting the identical cached result" # announce the idempotency check
  send_payment "$first_request_id" # same Request-Id, same body as request #1
  if [ "$LAST_BODY" = "$first_body" ]; then # SPEC.md: same key + same payload -> byte-identical cached result
    echo "load-test: idempotency check PASSED - replay returned the byte-identical result" # success message
  else # the replay diverged from the original - a real problem, not expected chaos noise
    echo "load-test: idempotency check FAILED - replay returned a different result" # failure message
    echo "  original: $first_body" # show what request #1 got
    echo "  replay:   $LAST_BODY" # show what the replay got
    fail=$((fail + 1)) # count this as a failure explicitly, on top of send_payment's own accounting
  fi # end the idempotency comparison
  echo "" # blank line before the summary
  echo "load-test summary: $pass passed, $fail failed (of $((BURST_COUNT + 1)) total requests)" # SPEC.md's required pass/fail summary
  [ "$fail" -eq 0 ] # exit 0 only if nothing failed - meaningful in burst mode, where no chaos is expected to be running
} # end run_burst

# run_duration: sustained low-rate traffic for a presenter to run chaos.sh commands alongside
run_duration() {
  echo "load-test: duration mode - $DURATION seconds at ${RATE} req/s through $ROUTER_URL" # announce the mode
  echo "load-test: run chaos.sh commands in another terminal now and watch the counts below update" # the whole point of this mode
  local end_time # unix timestamp to stop at
  end_time=$(($(date +%s) + DURATION)) # now plus the requested duration
  local sleep_interval # seconds between requests, derived from the requested rate
  sleep_interval=$(awk "BEGIN { print 1 / $RATE }") # e.g. rate=2 -> 0.5s between requests
  while [ "$(date +%s)" -lt "$end_time" ]; do # loop until the duration elapses
    send_payment "$(new_uuid)" # fire one request with a fresh Request-Id
    printf "\rload-test: pass=%d fail=%d " "$pass" "$fail" # overwrite the same line so counts visibly update live
    sleep "$sleep_interval" # pace requests at the requested rate
  done # end the duration loop
  echo "" # move off the overwritten line before the final summary
  echo "load-test summary: $pass passed, $fail failed" # final tally - failures here are expected during a chaos window, not a bug
} # end run_duration

router_status=$(curl -s -o /dev/null -w "%{http_code}" "$ROUTER_URL/nginx-health" 2>/dev/null || echo "000") # check the router is actually reachable before generating load
if [ "$router_status" != "200" ]; then # fail fast with a clear message rather than a wall of connection-refused errors
  echo "load-test: router not reachable at $ROUTER_URL (got $router_status) - is the compose stack up?" # explain the likely cause
  exit 1 # non-zero exit for scripting
fi # end the readiness check

if [ -n "$DURATION" ]; then # --duration was passed
  run_duration # sustained mode
else # no --duration - the default
  run_burst # burst mode
fi # end mode dispatch
