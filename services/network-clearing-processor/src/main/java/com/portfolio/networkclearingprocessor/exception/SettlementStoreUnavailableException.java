package com.portfolio.networkclearingprocessor.exception;

/**
 * Thrown when a {@code GET /settlements} read can't be completed because {@code clearing_db} is
 * unavailable. Maps to a 503 in {@link GlobalExceptionHandler}. Distinct from the Kafka listener's
 * write-path failure handling ({@code PaymentAuthorizedListener}), which deliberately lets a
 * persistence failure propagate uncaught instead of being wrapped here, so the listener container
 * never acknowledges the record (SPEC.md: a DB outage must pause consumption, not surface as an
 * HTTP-shaped error).
 */
public class SettlementStoreUnavailableException extends RuntimeException {

  public SettlementStoreUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
