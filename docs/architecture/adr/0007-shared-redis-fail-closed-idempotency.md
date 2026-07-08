# ADR-0007: Redis stays a single shared instance; fails closed, not open

## Status

Accepted

## Context

Kafka is split per region (ADR-0001) for blast-radius isolation. Redis, backing merchant-api's
idempotency check, is a tempting candidate for the same split - one Redis per region, symmetrical
with the two merchant-api instances. But the router (`router/nginx.conf`) has no session affinity:
it picks whichever region is healthy for each request independently, including specifically
*during* a `chaos.sh --kill-region-a` failover, which is exactly when a client is most likely to be
retrying an in-flight request. If Redis were split per region, a retry that lands on region-b after
the original attempt was recorded by region-a's Redis would find no record at all - the idempotency
check would silently pass as if this were a brand-new request, and the payment could be processed
twice. That failure mode is worse than what per-region Redis was meant to protect against, and it
would fail silently rather than loudly.

Separately: what should merchant-api do if Redis itself is unreachable? Skipping the idempotency
check and proceeding anyway ("fail open") keeps the client experience uninterrupted, but risks
processing a duplicate charge exactly when the safety net that would have caught it is unavailable.
Rejecting the request ("fail closed") protects against duplicate charges but means Redis
unavailability becomes client-visible unavailability of the whole payment flow.

## Decision

Redis stays a **single shared instance**, not split per-region. On Redis being unreachable,
merchant-api **fails closed**: returns `503` rather than skipping the idempotency check
(`IdempotencyRepository`/`IdempotencyStoreUnavailableException`).

## Rationale

A single shared instance is correct architecture here, not a shortcut: because the router has no
session affinity, an idempotent retry during a `chaos.sh --kill-region-a` failover can land on
either region's merchant-api instance. Splitting Redis per region would make that retry invisible to
whichever instance didn't see the original attempt - silently defeating idempotency at exactly the
moment (mid-failover) it matters most. A single shared store is the only topology where the
idempotency check sees every attempt regardless of which region handles it.

Failing closed is the deliberate choice for a payments system specifically: an availability cost
(clients see `503`s during a Redis outage) is preferable to a correctness cost (risking a duplicate
charge) when money is involved. A different domain with lower stakes for a duplicate action might
reasonably choose fail-open instead - this is not a universal default, it follows from what
merchant-api actually does.

## Options Considered

- **Redis split per region**, symmetrical with the two merchant-api instances (the same pattern
  Kafka uses, ADR-0001). Rejected: unlike Kafka, an idempotent retry can legitimately land on either
  region regardless of which region the original attempt hit, since the router has no session
  affinity - a per-region split would silently break the exact property idempotency exists to
  provide, particularly during a region failover.
- **Fail open on Redis unavailability** (skip the idempotency check, process the request anyway).
  Rejected: keeps the client experience uninterrupted, but risks a duplicate charge exactly when the
  safety net that would have caught it is unavailable - an unacceptable tradeoff for a payments flow.
- **Fail closed on Redis unavailability** (chosen) - a visible `503` rather than a silent
  duplicate-charge risk.

## Consequences

- A client's idempotent retry is caught correctly regardless of which region's merchant-api handles
  it, including mid-failover - the property that motivated keeping Redis unsplit in the first place.
- Redis becomes a single point of failure for the whole payment flow (both regions depend on it),
  demonstrated as its own resiliency pattern via `chaos.sh --fail-redis`/`--restore-redis` rather
  than treated as an afterthought - SPEC.md's seventh resiliency pattern exists specifically because
  of this tradeoff.
- Fail-closed means a Redis outage is a *visible* outage (clients see `503`s) rather than a silent
  risk of duplicate charges. This is the deliberate choice for a payments system: an availability
  cost is preferable to a correctness cost when money is involved. A different domain with lower
  stakes for a duplicate action might reasonably choose fail-open instead - this decision is
  specific to what merchant-api is (payments), not a universal default.
- No production-grade Redis high availability (replica set, Sentinel, cluster mode) is in scope
  here - a single instance is sufficient to demonstrate the resiliency *pattern* (fail-closed
  behavior), matching SPEC.md's explicit "illustrative sample" framing, the same way ADR-0006's
  single Postgres container isn't a claim about production database HA either.
