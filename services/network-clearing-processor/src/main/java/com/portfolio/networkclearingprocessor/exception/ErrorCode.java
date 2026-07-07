package com.portfolio.networkclearingprocessor.exception;

/** Stable, client-facing error codes - safe to expose, unlike exception messages/stack traces. */
public enum ErrorCode {
  VALIDATION_FAILED,
  SETTLEMENT_STORE_UNAVAILABLE,
  SETTLEMENT_NOT_FOUND,
  INTERNAL_ERROR
}
