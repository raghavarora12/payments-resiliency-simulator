package com.portfolio.paymentnetworkauthorizer.service;

import com.portfolio.paymentnetworkauthorizer.exception.MockAuthNetworkException;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizationStatus;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeRequest;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeResponse;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Simulates a payment network's external authorization check: randomized latency, a configurable
 * chance of a technical failure (SPEC.md), and a configurable chance of a business decline. Wrapped
 * in its own {@code @CircuitBreaker}, distinct from merchant-api's client-side breaker around the
 * REST call into this service entirely.
 *
 * <p>{@link #setForcedFailure} is the deterministic on/off switch {@code chaos.sh --fail-auth}
 * flips (via {@code ChaosEndpoint}, PLAN.md D7) - an {@code AtomicBoolean}, not a container
 * restart, so in-memory/DB state survives the toggle.
 */
@Service
public class MockAuthNetworkClient {

  private final long minLatencyMillis;
  private final long maxLatencyMillis;
  private final double failureRate;
  private final double declineRate;
  private final AtomicBoolean forcedFailure = new AtomicBoolean(false);

  public MockAuthNetworkClient(
      @Value("${payment-network-authorizer.mock-auth-network.min-latency}") Duration minLatency,
      @Value("${payment-network-authorizer.mock-auth-network.max-latency}") Duration maxLatency,
      @Value("${payment-network-authorizer.mock-auth-network.failure-rate}") double failureRate,
      @Value("${payment-network-authorizer.mock-auth-network.decline-rate}") double declineRate) {
    this.minLatencyMillis = minLatency.toMillis();
    this.maxLatencyMillis = maxLatency.toMillis();
    this.failureRate = failureRate;
    this.declineRate = declineRate;
  }

  @CircuitBreaker(name = "mock-auth-network")
  public AuthorizeResponse authorize(AuthorizeRequest request) {
    simulateLatency();
    if (forcedFailure.get() || ThreadLocalRandom.current().nextDouble() < failureRate) {
      throw new MockAuthNetworkException("Simulated mock auth network failure");
    }
    if (ThreadLocalRandom.current().nextDouble() < declineRate) {
      return new AuthorizeResponse(
          AuthorizationStatus.DECLINED, "MOCK_NETWORK_DECLINED", Instant.now());
    }
    return new AuthorizeResponse(AuthorizationStatus.APPROVED, null, Instant.now());
  }

  public void setForcedFailure(boolean forcedFailure) {
    this.forcedFailure.set(forcedFailure);
  }

  public boolean isForcedFailure() {
    return forcedFailure.get();
  }

  private void simulateLatency() {
    if (maxLatencyMillis <= minLatencyMillis) {
      return;
    }
    long millis = ThreadLocalRandom.current().nextLong(minLatencyMillis, maxLatencyMillis);
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while simulating mock auth network latency", e);
    }
  }
}
