package com.portfolio.networkclearingprocessor.exception;

/**
 * Thrown when {@code GET /settlements/{requestId}} finds no stored settlement. Maps to a 404 in
 * {@link GlobalExceptionHandler}.
 */
public class SettlementNotFoundException extends RuntimeException {

  public SettlementNotFoundException(String requestId) {
    super("No settlement found for request id " + requestId);
  }
}
