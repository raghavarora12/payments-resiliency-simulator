# ADR-0003: Idempotency key design (two-layer check, UUID format, 24h TTL)

## Status

Accepted

## Context

SPEC.md's first resiliency pattern is idempotency: the same `Request-Id` sent twice must return the
original result, not process (or charge) the payment twice. Two independent components in the
synchronous authorization path could each see a retried request:

1. **merchant-api**, the entry point, which has no database of its own beyond Redis.
2. **payment-network-authorizer**, which merchant-api calls internally, and which is the only
   service with a durable relational store for the authorization result.

A retried request can reach either layer independently: a client retry that never got a response
(e.g. the original TCP connection dropped) replays through merchant-api and hits Redis; but an
internal retry from merchant-api's own `@Retry` (if the first internal call succeeded server-side
but the response was lost) replays into the authorizer directly, bypassing Redis entirely. Only
checking at one layer would miss the other retry path.

SPEC.md also explicitly scopes real caller authentication out of the demo API. That has a direct
consequence for idempotency-key design: without per-caller auth, any well-formed `Request-Id` a
caller can guess or observe lets them retrieve *that* payment's result, whoever originally created
it. This isn't a flaw introduced by the idempotency design - it's an inherent consequence of
SPEC.md's no-auth scope - but it's worth naming explicitly rather than leaving it implicit.

## Decision

- **Two independent idempotency checks**, not one: merchant-api checks Redis before calling the
  authorizer (`IdempotencyService`/`IdempotencyRepository`); the authorizer separately checks
  `authorization_result` by `requestId` before invoking the mock auth network
  (`AuthorizationService`'s check-before-process). Either layer alone is insufficient given the two
  distinct retry paths above.
- **Same key + same payload** returns the cached/stored result unchanged (byte-identical response).
  **Same key + different payload** is rejected with `409 Conflict` - reusing a `Request-Id` for a
  different payment is caller error, not a legitimate retry, and silently accepting it would let a
  key collision (accidental or adversarial) overwrite what a different payment was supposed to mean.
- **UUID format required** on the idempotency-key header/field (rejected with `400` otherwise) - a
  cheap mitigation against casual key-guessing, given the no-auth scope above. Explicitly documented
  as a mitigation, not a substitute for real per-caller authorization scoping, which a production
  system would add via authenticated API keys.
- **Redis TTL: 24h** - long enough to cover realistic client-retry windows (network partitions,
  timeouts, redeploys) without keeping idempotency records indefinitely.

## Consequences

- A payment's idempotent replay is safe from either entry point (merchant-api's own retry logic, or
  a completely fresh client retry hitting merchant-api again), not just one.
- Two places to keep the idempotency semantics ("same key, same payload → cached; different payload
  → conflict") consistent, since it's implemented twice rather than in one shared component -
  acceptable here since the two layers use different storage technologies (Redis vs Postgres) and
  different data shapes, so a shared implementation would have added its own coupling cost.
- The UUID-format-only mitigation on request-id guessing is a known, documented limitation, not a
  real access-control boundary. Anyone auditing this repo for production-readiness should treat
  per-caller authorization as a required addition, not an optional hardening step.
