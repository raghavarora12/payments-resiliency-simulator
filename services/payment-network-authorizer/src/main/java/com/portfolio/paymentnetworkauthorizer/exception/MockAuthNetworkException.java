package com.portfolio.paymentnetworkauthorizer.exception;

/**
 * Thrown by {@code MockAuthNetworkClient} to simulate a failed call to the external auth network
 * (SPEC.md's configurable failure-injection rate). Never reaches a client directly - {@code
 * AuthorizationService} catches it and translates it to {@link
 * AuthorizationStoreUnavailableException}.
 */
public class MockAuthNetworkException extends RuntimeException {

  public MockAuthNetworkException(String message) {
    super(message);
  }
}
