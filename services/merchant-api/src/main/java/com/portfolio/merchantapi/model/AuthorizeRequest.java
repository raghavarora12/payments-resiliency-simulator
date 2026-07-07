package com.portfolio.merchantapi.model;

import java.math.BigDecimal;

/**
 * Request body sent to payment-network-authorizer's internal {@code POST /internal/authorize}
 * endpoint - see docs/api/payment-network-authorizer.openapi.yaml, the contract of record.
 */
public record AuthorizeRequest(
    BigDecimal amount, String cardToken, String requestId, String region, String correlationId) {

  @Override
  public String toString() {
    return "AuthorizeRequest[amount="
        + amount
        + ", cardToken="
        + CardTokenMasker.mask(cardToken)
        + ", requestId="
        + requestId
        + ", region="
        + region
        + ", correlationId="
        + correlationId
        + "]";
  }
}
