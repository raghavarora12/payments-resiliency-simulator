package com.portfolio.networkclearingprocessor.exception;

/**
 * Thrown by {@code MockClearingNetworkClient} to simulate a failed call to the external clearing
 * network (SPEC.md's configurable failure-injection rate). Never reaches a client directly - {@code
 * ClearingService} catches it, once {@code @Retry}'s attempts are exhausted, and records a {@code
 * FAILED} settlement (PLAN.md D11) rather than propagating it further.
 */
public class MockClearingNetworkException extends RuntimeException {

  public MockClearingNetworkException(String message) {
    super(message);
  }
}
