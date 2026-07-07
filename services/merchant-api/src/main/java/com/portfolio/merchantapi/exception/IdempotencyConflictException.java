package com.portfolio.merchantapi.exception;

/**
 * Thrown when a request reuses a {@code Request-Id} already associated with a different payload
 * (different amount or card token) - per PLAN.md D8, this is a 409, not a cache hit.
 */
public class IdempotencyConflictException extends RuntimeException {

  public IdempotencyConflictException(String requestId) {
    super("Request-Id " + requestId + " was already used with a different payload");
  }
}
