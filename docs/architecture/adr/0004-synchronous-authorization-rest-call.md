# ADR-0004: Synchronous REST for authorization, with two independent breaker layers

## Status

Accepted

## Context

Real payment networks split real-time authorization from batch clearing/settlement (SPEC.md) - a
merchant needs an approve/decline decision immediately, while the money actually moving between
institutions happens asynchronously afterward. That split has to show up somewhere in this system's
call structure between merchant-api and payment-network-authorizer.

Two shapes were possible: an async accept-and-poll pattern (merchant-api returns "accepted",
client polls or gets a webhook later), or a synchronous call that blocks until the authorizer has a
real decision. A poll-based design would be a worse simulation of the real thing (real
card-present/card-not-present authorization is synchronous from the merchant's point of view - the
terminal doesn't get an "accepted, check back later" response), and it would also mean inventing a
polling contract not otherwise motivated by anything in this system, purely to route around a
straightforward synchronous call.

Once authorization is synchronous, merchant-api is now making a real network call to another
service that can be slow or down - the same kind of dependency the mocked auth network already is
for the authorizer itself, just one hop further out.

## Decision

`POST /internal/authorize` is a synchronous REST call from merchant-api to
payment-network-authorizer, and the response *is* the client-visible result (no polling). This call
is guarded by its own Resilience4j `@CircuitBreaker` + `@Retry` on merchant-api's side
(`AuthorizerClient`, breaker name `authorizer`), entirely independent of the authorizer's own
`@CircuitBreaker` around its mocked auth network (`MockAuthNetworkClient`, breaker name
`mock-auth-network`).

## Rationale

A synchronous call is the more faithful simulation: real card-present/card-not-present
authorization is synchronous from the merchant's point of view (the terminal doesn't get an
"accepted, check back later" response), so an async accept-and-poll design would both misrepresent
the real thing and require inventing a polling contract not otherwise motivated by anything in this
system - added complexity purely to route around a straightforward call.

The two independently-named breakers exist because they protect against different failure modes
that must be able to trip separately: the authorizer being slow/down/unreachable (merchant-api's
own breaker) versus the authorizer being up but the mocked auth network behind it failing (the
authorizer's own breaker). If merchant-api relied solely on the authorizer's internal breaker, a
slow-but-not-failed authorizer would hang every merchant-api request indefinitely - defense in depth
is required precisely because the two services can't see each other's internal health.

## Options Considered

- **Async accept-and-poll** (merchant-api returns "accepted", client polls or receives a webhook for
  the real result later). Rejected: a worse simulation of real synchronous authorization, and it
  would require inventing a polling contract with no other motivation in this system.
- **Synchronous call, but relying only on the authorizer's own `@CircuitBreaker`** (no separate
  client-side breaker on merchant-api). Rejected: a breaker on the authorizer's side only protects
  against the mocked auth network failing - it does nothing if the authorizer itself is merely slow
  or network-unreachable from merchant-api, which is exactly the failure mode a client-side breaker
  exists to catch.
- **Synchronous call with a shared/single breaker name across both hops.** Rejected: would conflate
  two distinct failure domains into one signal, losing the ability to distinguish (and demo, via
  `chaos.sh --fail-auth`) "the authorizer is unreachable" from "the authorizer is fine but its
  upstream mock network is failing."

## Consequences

- A client gets a real approve/decline result on the same request, matching how real-time
  authorization actually behaves - `POST /payments` in `merchant-api.openapi.yaml` returns the
  decision directly, not an accept-style 202.
- merchant-api needs defense-in-depth around this call independent of whatever protection the
  authorizer has internally - if merchant-api only relied on the authorizer's own breaker, a slow
  (not failed) authorizer would still hang every merchant-api request indefinitely.
- Two separately-named breakers with independent state (`authorizer` on the client side,
  `mock-auth-network` on the authorizer's own side) means `chaos.sh --fail-auth` can be observed
  tripping *both* in sequence during a live demo: the authorizer's own breaker opens first (the
  mock network is genuinely failing), which starts producing errors/timeouts back to merchant-api,
  which then trips merchant-api's client-side breaker too once its own failure threshold is
  crossed - a realistic cascading-failure-then-containment story, not a single flat toggle. This
  cascading behavior was designed from Phase 4 but not actually happening in practice until
  Phase 15 fixed a missing `aspectjweaver` dependency that had left merchant-api's own breaker
  permanently inert (every call made exactly one attempt, the breaker never opened) - see
  ADR-0002's Consequences for the root cause. Live-reverified post-fix: `CallNotPermittedException:
  CircuitBreaker 'authorizer' is OPEN` now genuinely appears in merchant-api's logs during
  `--fail-auth`.
- `@TimeLimiter` was originally specified (PLAN.md's initial wording) alongside `@Retry` +
  `@CircuitBreaker`, but dropped for `AuthorizerClient` specifically due to a Resilience4j
  composition gap with non-`CompletableFuture` return types (see ADR-0002's consequences and
  `AuthorizerClient`'s Javadoc) - the `RestClient`'s own connect/read timeout does the same
  hung-call-bounding job instead.
