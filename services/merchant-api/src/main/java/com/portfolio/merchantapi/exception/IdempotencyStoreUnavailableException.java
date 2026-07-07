package com.portfolio.merchantapi.exception;

/**
 * Thrown when Redis is unreachable. merchant-api fails closed on this - per PLAN.md D15, a request
 * is rejected (503) rather than processed without an idempotency check, to avoid risking a
 * duplicate charge. Maps to a 503 in {@link GlobalExceptionHandler}.
 */
public class IdempotencyStoreUnavailableException extends PaymentProcessingException {

  public IdempotencyStoreUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
