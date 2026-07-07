package com.portfolio.merchantapi.exception;

/**
 * Base type for failures encountered while processing a payment through a downstream dependency
 * (payment-network-authorizer, Redis). Subtypes exist for failure modes that need a distinct
 * client-facing status code; this base type itself maps to a generic 502 in {@link
 * GlobalExceptionHandler}.
 */
public class PaymentProcessingException extends RuntimeException {

  public PaymentProcessingException(String message) {
    super(message);
  }

  public PaymentProcessingException(String message, Throwable cause) {
    super(message, cause);
  }
}
