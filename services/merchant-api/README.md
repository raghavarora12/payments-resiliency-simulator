# merchant-api

The merchant-facing entry point for the Payments Resiliency Simulator (see the root
[SPEC.md](../../SPEC.md)). Accepts a payment, checks idempotency, and synchronously delegates
authorization to `payment-network-authorizer` - the caller gets a real approved/declined result
back, no polling.

## Endpoints

See [docs/api/merchant-api.openapi.yaml](../../docs/api/merchant-api.openapi.yaml) for the full
contract. Summary:

| Endpoint | Notes |
|---|---|
| `POST /payments` | Body: `amount`, `cardToken`. Header: `Request-Id` (UUID, required) - replaying the same `Request-Id` with the same body returns the original result; a different body is a `409`. |
| `GET /payments/{id}` | `id` is the original `Request-Id`. Proxies to payment-network-authorizer's stored result - merchant-api keeps no database of its own. |

## How a request flows

1. `PaymentController` validates the request, then asks `IdempotencyService` whether `Request-Id`
   has been seen before (Redis-backed, via `IdempotencyRepository`).
2. On a cache miss, `PaymentService` calls `AuthorizerClient`, which makes the internal REST call
   to payment-network-authorizer, guarded by its own `@CircuitBreaker` + `@Retry`.
3. The result is cached in Redis and returned to the caller.

If Redis is unreachable, the request fails closed (`503`) rather than skipping the idempotency
check - see `IdempotencyRepository`.

## Resilience notes

`AuthorizerClient` uses `@CircuitBreaker` + `@Retry`, not `@TimeLimiter`: Resilience4j's
`@Retry` doesn't reliably re-invoke a method that returns `CompletableFuture` (a known upstream gap
- see the class Javadoc for the specific issue links), so bounding a hung call is instead done via
the `RestClient`'s own read-timeout (`AuthorizerClientConfig`), which produces the same
client-visible `AuthorizationTimeoutException` outcome.

## Running locally

Needs a local Redis (`docker run -p 6379:6379 redis:7-alpine`) and payment-network-authorizer
reachable at `AUTHORIZER_BASE_URL` (defaults to `http://localhost:8090`). Region defaults to
`region-a` (`REGION` env var).

```
./gradlew :services:merchant-api:bootRun
```

## Tests

`./gradlew :services:merchant-api:test` - unit tests for the idempotency/authorization logic, a
`MockRestServiceServer`-backed test of `AuthorizerClient`'s HTTP-error translation, a
Testcontainers-backed test of the real Redis round-trip, and a `@WebMvcTest` for request
validation.
