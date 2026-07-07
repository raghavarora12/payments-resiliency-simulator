package com.portfolio.merchantapi.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/**
 * Request body for {@code POST /payments}. The idempotency key travels as a header, not a body
 * field - see {@code PaymentController}.
 */
public record PaymentRequest(@NotNull @Positive BigDecimal amount, @NotBlank String cardToken) {

  @Override
  public String toString() {
    return "PaymentRequest[amount="
        + amount
        + ", cardToken="
        + CardTokenMasker.mask(cardToken)
        + "]";
  }
}
