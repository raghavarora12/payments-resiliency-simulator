package com.portfolio.merchantapi.exception;

/** Stable, client-facing error codes - safe to expose, unlike exception messages/stack traces. */
public enum ErrorCode {
  VALIDATION_FAILED,
  IDEMPOTENCY_CONFLICT,
  IDEMPOTENCY_STORE_UNAVAILABLE,
  AUTHORIZATION_TIMEOUT,
  AUTHORIZATION_UNAVAILABLE,
  PAYMENT_NOT_FOUND,
  RATE_LIMITED,
  INTERNAL_ERROR
}
