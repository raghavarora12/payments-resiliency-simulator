package com.portfolio.merchantapi.exception;

/**
 * Thrown when payment-network-authorizer is unreachable outright: the client-side circuit breaker
 * is open, the connection is refused, or retries are exhausted against a connection failure. Maps
 * to a 503 in {@link GlobalExceptionHandler}.
 */
public class AuthorizationUnavailableException extends PaymentProcessingException {

  public AuthorizationUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
