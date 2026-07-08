package com.portfolio.networkclearingprocessor.model;

/**
 * Terminal outcome of a clearing attempt. {@code FAILED} is PLAN.md D11's dead-letter mechanism - a
 * status column, not a separate DLQ topic - written once the mock clearing network's
 * retry-with-backoff is exhausted (SPEC.md); the message is still acknowledged, since the failure
 * itself has been durably recorded.
 */
public enum SettlementStatus {
  CLEARED,
  FAILED
}
