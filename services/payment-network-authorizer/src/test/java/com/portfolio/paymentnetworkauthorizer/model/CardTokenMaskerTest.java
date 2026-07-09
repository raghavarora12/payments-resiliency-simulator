package com.portfolio.paymentnetworkauthorizer.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CardTokenMaskerTest {

  @Test
  void masksAllButTheLastFourCharacters() {
    assertThat(CardTokenMasker.mask("tok_synthetic_4242424242424242")).isEqualTo("****4242");
  }

  @Test
  void masksCompletelyWhenTokenIsTooShortToLeaveAPrefix() {
    assertThat(CardTokenMasker.mask("abc")).isEqualTo("****");
    assertThat(CardTokenMasker.mask(null)).isEqualTo("****");
  }
}
