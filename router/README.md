# router

Active-active reverse proxy in front of the two `merchant-api` regions (see the root
[SPEC.md](../SPEC.md)). Nginx OSS (PLAN.md D6) - a single lightweight container, no JVM cost,
config that directly expresses "two backends, mark one down after N failures, retry an in-flight
request against the survivor."

## Passive health checks only

Nginx OSS supports **passive** health checks only - it reacts to real proxied requests failing
(`max_fails`/`fail_timeout` in `nginx.conf`'s `upstream` block), it does **not** poll
`/actuator/health` or any other endpoint. (Active health checks that do poll an endpoint are an
Nginx Plus - the paid product - feature, not available in the OSS build this project uses.)

Concretely, this means:
- Killing a region (`chaos.sh --kill-region-a`) is only detected once Nginx actually tries to proxy
  a request there and it fails - there's no background probe catching it earlier.
- The "zero failed client requests" claim depends entirely on `proxy_next_upstream` transparently
  retrying that same failed in-flight request against the surviving region, *not* on
  `max_fails`/`fail_timeout` alone (those only stop routing *future* requests to the dead region -
  they don't rescue the request that just failed).
- This only works under **continuous traffic**. If no requests are in flight when a region goes
  down, there's nothing for the passive check to react to yet - the demo's `load-test.sh` needs to
  be running in its duration/rate mode (Phase 9) during a `chaos.sh --kill-region-a` walkthrough,
  not just a one-shot burst that finishes before the chaos command runs.

This behavior is verified explicitly in Phase 15's end-to-end walkthrough, not just asserted here.

## Config

`nginx.conf` - upstream block listing both `merchant-api-region-a`/`merchant-api-region-b`
containers (PLAN.md D14 naming), `proxy_next_upstream` configured for connection failures and 5xx
responses, capped at 2 attempts (one per region) so a simultaneous double-outage fails fast instead
of looping.
