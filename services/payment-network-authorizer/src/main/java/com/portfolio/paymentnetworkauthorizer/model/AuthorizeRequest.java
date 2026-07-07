package com.portfolio.paymentnetworkauthorizer.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;

/**
 * Request body for {@code POST /internal/authorize} - see
 * docs/api/payment-network-authorizer.openapi.yaml, the contract of record.
 */
public record AuthorizeRequest(
    @NotNull @PositiveOrZero BigDecimal amount,
    @NotBlank String cardToken,
    @NotBlank @Pattern(regexp = Patterns.UUID) String requestId,
    @NotBlank @Pattern(regexp = "region-a|region-b") String region,
    @NotBlank @Pattern(regexp = Patterns.UUID) String correlationId) {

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
