package com.portfolio.paymentnetworkauthorizer.exception;

/**
 * Thrown when {@code GET /internal/authorize/{requestId}} finds no stored result. Maps to a 404 in
 * {@link GlobalExceptionHandler}.
 */
public class PaymentNotFoundException extends RuntimeException {

  public PaymentNotFoundException(String requestId) {
    super("No authorization result found for request id " + requestId);
  }
}
