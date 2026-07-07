package com.portfolio.networkclearingprocessor.model;

import java.math.BigDecimal;
import java.time.Instant;

/** Response body for {@code GET /settlements} and {@code GET /settlements/{id}}. */
public record SettlementResponse(
    String requestId,
    String correlationId,
    String region,
    BigDecimal amount,
    SettlementStatus status,
    String reason,
    Instant authorizedAt,
    Instant settledAt) {

  public static SettlementResponse from(SettlementEntity entity) {
    return new SettlementResponse(
        entity.requestId(),
        entity.correlationId(),
        entity.region(),
        entity.amount(),
        entity.status(),
        entity.reason(),
        entity.authorizedAt(),
        entity.settledAt());
  }
}
