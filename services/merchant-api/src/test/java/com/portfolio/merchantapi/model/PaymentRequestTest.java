package com.portfolio.merchantapi.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PaymentRequestTest {

  @Test
  void toStringMasksTheCardToken() {
    PaymentRequest request = new PaymentRequest(new BigDecimal("49.99"), "tok_synthetic_4242");

    String rendered = request.toString();

    assertThat(rendered).contains("****4242").doesNotContain("tok_synthetic_4242");
  }
}
