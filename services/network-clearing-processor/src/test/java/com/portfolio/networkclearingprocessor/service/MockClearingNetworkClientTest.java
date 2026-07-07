package com.portfolio.networkclearingprocessor.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.portfolio.networkclearingprocessor.exception.MockClearingNetworkException;
import com.portfolio.networkclearingprocessor.model.PaymentAuthorizedEvent;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class MockClearingNetworkClientTest {

  private static final PaymentAuthorizedEvent EVENT =
      new PaymentAuthorizedEvent(
          1,
          "PaymentAuthorized",
          "eeeeeeee-5717-4562-b3fc-2c963f66afa6",
          "3fa85f64-5717-4562-b3fc-2c963f66afa6",
          "9c858901-8a57-4791-81fe-4c455b099bc9",
          "region-a",
          new BigDecimal("10.00"),
          Instant.parse("2026-07-07T12:00:00Z"));

  @Test
  void succeedsWhenFailureRateIsZero() {
    MockClearingNetworkClient client = client(0.0);

    assertThatCode(() -> client.clear(EVENT)).doesNotThrowAnyException();
  }

  @Test
  void throwsWhenFailureRateIsOne() {
    MockClearingNetworkClient client = client(1.0);

    assertThatThrownBy(() -> client.clear(EVENT)).isInstanceOf(MockClearingNetworkException.class);
  }

  @Test
  void forcedFailureFailsEveryCallRegardlessOfFailureRate() {
    MockClearingNetworkClient client = client(0.0);

    client.setForcedFailure(true);

    assertThatThrownBy(() -> client.clear(EVENT)).isInstanceOf(MockClearingNetworkException.class);
  }

  @Test
  void restoringAfterAForcedFailureResumesNormalOperation() {
    MockClearingNetworkClient client = client(0.0);
    client.setForcedFailure(true);

    client.setForcedFailure(false);

    assertThatCode(() -> client.clear(EVENT)).doesNotThrowAnyException();
  }

  private static MockClearingNetworkClient client(double failureRate) {
    return new MockClearingNetworkClient(Duration.ZERO, Duration.ZERO, failureRate);
  }
}
