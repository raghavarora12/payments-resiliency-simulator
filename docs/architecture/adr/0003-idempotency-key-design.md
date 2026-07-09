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
  (`AuthorizationService`'s check-before-process).
- **Same key + same payload** returns the cached/stored result unchanged (byte-identical response).
  **Same key + different payload** is rejected with `409 Conflict`.
- **UUID format required** on the idempotency-key header/field (rejected with `400` otherwise).
- **Redis TTL: 24h.**

## Rationale

- The two checks are independent because a retried request can reach either layer on its own: a
  client retry that never got a response (e.g. the original TCP connection dropped) replays through
  merchant-api and hits Redis; an internal retry from merchant-api's own `@Retry` (if the first
  internal call succeeded server-side but the response was lost) replays into the authorizer
  directly, bypassing Redis entirely. Checking at only one layer would miss whichever retry path
  doesn't pass through it.
- `409` on a payload mismatch, rather than silently accepting it, is what makes reusing a
  `Request-Id` for a different payment a loud caller error instead of a silent key collision that
  could overwrite what a different payment was supposed to mean - correctness over convenience,
  matching a payments system's stakes.
- The UUID-format check is a cheap mitigation given SPEC.md's explicit no-auth scope: without
  per-caller authentication, any well-formed `Request-Id` a caller can guess or observe lets them
  retrieve that payment's result. Requiring UUID format raises the cost of casual guessing; it does
  not close the gap, which is named explicitly rather than left implicit.
- 24h is long enough to cover realistic client-retry windows (network partitions, timeouts,
  redeploys) without keeping idempotency records indefinitely.

## Options Considered

- **Single idempotency check (Redis only, or authorizer-DB only), not two.** Rejected: each layer
  alone misses one of the two independent retry paths described above - a real production gap, not
  a theoretical one, given merchant-api's own `@Retry` around the authorizer call.
- **Fail open on a payload mismatch** (process the new payload, overwrite the old result). Rejected:
  makes a key collision a silent correctness bug instead of a loud, caller-visible `409`.
  Unacceptable when the payload in question is a payment amount/card token.
  - **No format requirement on `Request-Id`.** Rejected: given no-auth is explicitly out of scope
    (SPEC.md), leaving the key entirely unconstrained makes casual key-guessing free. Requiring UUID
    format is a low-cost mitigation even though it is not a real access-control boundary.
- **No TTL (retain idempotency records forever).** Rejected: unbounded growth for no corresponding
  benefit - no realistic client retry needs a window longer than 24h, and this is a demo system, not
  one with a documented dispute/chargeback retention requirement that would justify longer.

## Consequences

- A payment's idempotent replay is safe from either entry point (merchant-api's own retry logic, or
  a completely fresh client retry hitting merchant-api again), not just one. Phase 15 found that
  merchant-api's own `@Retry` around the authorizer call had been silently inert since Phase 4 (a
  missing `aspectjweaver` dependency, see ADR-0002's Consequences) - meaning the "internal retry
  replays into the authorizer directly" scenario this ADR's Rationale describes was, until that fix,
  theoretical rather than an exercised path. It is now real: retries genuinely happen, making the
  authorizer's own idempotent check-before-process the thing actually protecting against a
  duplicate mock-auth-network call during a retry storm, not just a defense-in-depth line on paper.
- Two places to keep the idempotency semantics ("same key, same payload → cached; different payload
  → conflict") consistent, since it's implemented twice rather than in one shared component -
  acceptable here since the two layers use different storage technologies (Redis vs Postgres) and
  different data shapes, so a shared implementation would have added its own coupling cost.
- The UUID-format-only mitigation on request-id guessing is a known, documented limitation, not a
  real access-control boundary. Anyone auditing this repo for production-readiness should treat
  per-caller authorization as a required addition, not an optional hardening step.
