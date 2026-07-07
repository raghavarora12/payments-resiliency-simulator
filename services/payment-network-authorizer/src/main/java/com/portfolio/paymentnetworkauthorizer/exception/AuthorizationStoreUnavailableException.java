package com.portfolio.paymentnetworkauthorizer.exception;

/**
 * Thrown when an authorization request can't be completed because a downstream dependency is
 * unavailable - today that's the mock auth network's circuit breaker being open or the simulated
 * call itself failing; Phase 5b adds the same mapping for {@code authorizer_db} being down. Named
 * after the OpenAPI contract's {@code AUTHORIZATION_STORE_UNAVAILABLE} error code, which covers
 * both cases. Maps to a 503 in {@link GlobalExceptionHandler}.
 */
public class AuthorizationStoreUnavailableException extends RuntimeException {

  public AuthorizationStoreUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
