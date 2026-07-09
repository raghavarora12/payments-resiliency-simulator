# ADR-0002: Resilience4j over alternatives for circuit breaker/retry/rate-limiter

## Status

Accepted

## Context

SPEC.md requires three declarative resiliency patterns across the three services: circuit breakers
(merchant-api → authorizer, authorizer → mock auth network), retry with backoff
(network-clearing-processor → mock clearing network), and rate limiting (merchant-api's public
`POST /payments` endpoint). CLAUDE.md's design standard is explicit that these must be "declarative
Resilience4j annotations, not hand-rolled" - the resiliency behavior itself is the thing being
demonstrated, so it needs to be visible in the code as configuration, not buried in imperative
retry loops.

## Decision

Resilience4j (`io.github.resilience4j:resilience4j-spring-boot4`), applied via annotations
(`@CircuitBreaker`, `@Retry`, `@RateLimiter`) on real Spring-proxied bean methods, configured
through `resilience4j.*` properties in each service's `application.yml` rather than hand-rolled
`try`/`catch`/loop logic.

## Rationale

One library covering all three required patterns under a single, consistent
annotation/configuration model is materially simpler to reason about and demo than stitching
together multiple libraries - a reviewer reads `resilience4j.*` in `application.yml` once and
understands every breaker/retry/rate-limiter in the system, rather than learning a different
mental model per pattern. First-class Spring Boot 4 autoconfiguration
(`resilience4j-spring-boot4`) also means the resiliency behavior stays declarative, matching
CLAUDE.md's explicit standard that these patterns be annotations, not hand-rolled control flow -
the behavior itself is what's being demonstrated, so it needs to be visible as configuration.

## Options Considered

- **Netflix Hystrix** - the historically dominant choice, but has been in maintenance mode/archived
  by Netflix for years, with no Spring Boot 3/4 support. Rejected: not viable for new code.
- **Spring Retry** (`spring-retry`) - covers retry-with-backoff via `@Retryable`, but has no circuit
  breaker or rate-limiter primitive at all. Rejected: would need pairing with a second library
  anyway, defeating the "one consistent model" goal.
- **Sentinel (Alibaba)** - has circuit breaker/rate-limiter support, but is a heavier operational
  footprint (typically paired with a Sentinel dashboard/control-plane) than a single-JVM demo needs,
  and has less first-class Spring Boot autoconfiguration support than Resilience4j. Rejected on
  operational-cost grounds.
- **Resilience4j** (chosen) - purpose-built as Hystrix's spiritual successor, first-class Spring
  Boot 4 autoconfiguration, covers circuit breaker, retry, rate limiter, and time limiter under one
  model.

## Consequences

- One library covers all three required patterns (circuit breaker, retry, rate limiter) with a
  consistent configuration shape, instead of stitching together multiple libraries.
- Configuration lives in YAML, which is what makes `chaos.sh` a meaningful demo: flipping a
  breaker open or watching a retry back off is a property-driven behavior a reviewer can read
  directly in `application.yml`, not something buried in Java control flow.
- The annotations only take effect through a real Spring AOP proxy - every service in this repo
  had to be careful to invoke annotated methods through injected beans, never via self-invocation
  within the same class (documented repeatedly in this codebase's Javadoc, e.g.
  `AuthorizationService`/`AuthorizationPersistenceService`/`MockAuthNetworkClient`'s split). This is
  a real Spring AOP limitation, not specific to Resilience4j, but it shaped how services were
  decomposed into separate beans.
- Resilience4j's `@Retry` does not reliably compose with `@TimeLimiter` for methods returning a
  plain (non-`CompletableFuture`) type - documented in merchant-api's `AuthorizerClient` Javadoc as
  a known upstream gap (resilience4j/resilience4j#823, #971, #984). Worked around there by bounding
  the call via the underlying `RestClient`'s own connect/read timeout instead of `@TimeLimiter`.
- A second, more consequential gotcha found live in Phase 15: Resilience4j's `@CircuitBreaker`/
  `@Retry` are real AspectJ `@Aspect` classes, which require `aspectjweaver` on the classpath to be
  turned into proxying advisors at all - without it, Spring silently never advises the bean (no
  error, no warning; the annotations just become inert, indistinguishable from a correctly-working
  no-op until pushed hard enough with live chaos traffic to notice retries/breaker-opens never
  happen). `resilience4j-spring-boot4` alone does not pull this in. payment-network-authorizer and
  network-clearing-processor got `aspectjweaver` for free, transitively, via
  `spring-boot-starter-data-jpa` (`spring-data-jpa` → `spring-aspects` → `aspectjweaver`);
  merchant-api has no direct database dependency and silently lacked it from Phase 4 until Phase 15
  found and fixed it (`implementation("org.springframework:spring-aspects")` added explicitly to
  `services/merchant-api/build.gradle.kts`). Any future service in this repo that uses
  `@CircuitBreaker`/`@Retry`/`@RateLimiter` without also depending on Spring Data JPA needs this
  dependency declared explicitly - it is not safe to assume `resilience4j-spring-boot4` alone is
  sufficient.
