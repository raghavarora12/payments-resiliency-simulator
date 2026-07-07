package com.portfolio.merchantapi.exception;

/**
 * Thrown when {@code GET /payments/{id}} finds no stored authorization result for the given id
 * (idempotency key) at payment-network-authorizer. Maps to a 404 in {@link GlobalExceptionHandler}.
 */
public class PaymentNotFoundException extends RuntimeException {

  public PaymentNotFoundException(String paymentId) {
    super("No payment found for id " + paymentId);
  }
}
