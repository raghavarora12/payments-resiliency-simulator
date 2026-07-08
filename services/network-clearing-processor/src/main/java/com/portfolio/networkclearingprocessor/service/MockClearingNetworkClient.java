package com.portfolio.networkclearingprocessor.service;

import com.portfolio.networkclearingprocessor.exception.MockClearingNetworkException;
import com.portfolio.networkclearingprocessor.model.PaymentAuthorizedEvent;
import io.github.resilience4j.retry.annotation.Retry;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Simulates the payment network's external clearing/settlement check: randomized latency and a
 * configurable chance of a technical failure (SPEC.md). Unlike {@code MockAuthNetworkClient}, this
 * has no circuit breaker of its own - SPEC.md scopes this component's resiliency pattern to
 * retry-with-backoff only, wrapped in {@code @Retry} right here so a real Spring proxy applies it
 * (not self-invoked from {@code ClearingService}).
 *
 * <p>{@link #setForcedFailure} is the deterministic on/off switch {@code chaos.sh --fail-clearing}
 * flips (via {@code ChaosEndpoint}, PLAN.md D7) - an {@code AtomicBoolean}, not a container
 * restart, so in-memory/DB state survives the toggle.
 */
@Service
public class MockClearingNetworkClient {

  private final long minLatencyMillis;
  private final long maxLatencyMillis;
  private final double failureRate;
  private final AtomicBoolean forcedFailure = new AtomicBoolean(false);

  public MockClearingNetworkClient(
      @Value("${network-clearing-processor.mock-clearing-network.min-latency}") Duration minLatency,
      @Value("${network-clearing-processor.mock-clearing-network.max-latency}") Duration maxLatency,
      @Value("${network-clearing-processor.mock-clearing-network.failure-rate}")
          double failureRate) {
    this.minLatencyMillis = minLatency.toMillis();
    this.maxLatencyMillis = maxLatency.toMillis();
    this.failureRate = failureRate;
  }

  @Retry(name = "mock-clearing-network")
  public void clear(PaymentAuthorizedEvent event) {
    simulateLatency();
    if (forcedFailure.get() || ThreadLocalRandom.current().nextDouble() < failureRate) {
      throw new MockClearingNetworkException("Simulated mock clearing network failure");
    }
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
      throw new IllegalStateException(
          "Interrupted while simulating mock clearing network latency", e);
    }
  }
}
