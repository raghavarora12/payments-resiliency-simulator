package com.portfolio.paymentnetworkauthorizer.exception;

/** Stable, client-facing error codes - safe to expose, unlike exception messages/stack traces. */
public enum ErrorCode {
  VALIDATION_FAILED,
  AUTHORIZATION_STORE_UNAVAILABLE,
  PAYMENT_NOT_FOUND,
  INTERNAL_ERROR
}
