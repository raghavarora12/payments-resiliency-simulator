package com.portfolio.merchantapi.exception;

/**
 * Thrown when the call to payment-network-authorizer exceeds the Resilience4j {@code TimeLimiter}
 * budget, including after retries. Maps to a 504 in {@link GlobalExceptionHandler}.
 */
public class AuthorizationTimeoutException extends PaymentProcessingException {

  public AuthorizationTimeoutException(String message, Throwable cause) {
    super(message, cause);
  }
}
