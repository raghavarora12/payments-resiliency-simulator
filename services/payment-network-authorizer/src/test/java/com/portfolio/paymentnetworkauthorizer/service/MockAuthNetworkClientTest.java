package com.portfolio.paymentnetworkauthorizer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.portfolio.paymentnetworkauthorizer.exception.MockAuthNetworkException;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizationStatus;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeRequest;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeResponse;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class MockAuthNetworkClientTest {

  private static final AuthorizeRequest REQUEST =
      new AuthorizeRequest(
          new BigDecimal("10.00"),
          "tok_synthetic_4242",
          "3fa85f64-5717-4562-b3fc-2c963f66afa6",
          "region-a",
          "9c858901-8a57-4791-81fe-4c455b099bc9");

  @Test
  void approvesWhenFailureAndDeclineRatesAreZero() {
    MockAuthNetworkClient client = client(0.0, 0.0);

    AuthorizeResponse response = client.authorize(REQUEST);

    assertThat(response.result()).isEqualTo(AuthorizationStatus.APPROVED);
    assertThat(response.reason()).isNull();
  }

  @Test
  void declinesWhenDeclineRateIsOne() {
    MockAuthNetworkClient client = client(0.0, 1.0);

    AuthorizeResponse response = client.authorize(REQUEST);

    assertThat(response.result()).isEqualTo(AuthorizationStatus.DECLINED);
    assertThat(response.reason()).isEqualTo("MOCK_NETWORK_DECLINED");
  }

  @Test
  void throwsWhenFailureRateIsOne() {
    MockAuthNetworkClient client = client(1.0, 0.0);

    assertThatThrownBy(() -> client.authorize(REQUEST))
        .isInstanceOf(MockAuthNetworkException.class);
  }

  @Test
  void forcedFailureFailsEveryCallRegardlessOfFailureRate() {
    MockAuthNetworkClient client = client(0.0, 0.0);

    client.setForcedFailure(true);

    assertThatThrownBy(() -> client.authorize(REQUEST))
        .isInstanceOf(MockAuthNetworkException.class);
  }

  @Test
  void restoringAfterAForcedFailureResumesNormalOperation() {
    MockAuthNetworkClient client = client(0.0, 0.0);
    client.setForcedFailure(true);

    client.setForcedFailure(false);

    assertThat(client.authorize(REQUEST).result()).isEqualTo(AuthorizationStatus.APPROVED);
  }

  private static MockAuthNetworkClient client(double failureRate, double declineRate) {
    return new MockAuthNetworkClient(Duration.ZERO, Duration.ZERO, failureRate, declineRate);
  }
}
