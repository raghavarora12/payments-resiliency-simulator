package com.portfolio.merchantapi.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class AuthorizeRequestTest {

  @Test
  void toStringMasksTheCardTokenAndKeepsEverythingElseReadable() {
    AuthorizeRequest request =
        new AuthorizeRequest(
            new BigDecimal("10.00"),
            "tok_synthetic_4242424242424242",
            "req-1",
            "region-a",
            "corr-1");

    String rendered = request.toString();

    assertThat(rendered).contains("****4242").doesNotContain("4242424242424242");
    assertThat(rendered).contains("req-1", "region-a", "corr-1");
  }
}
