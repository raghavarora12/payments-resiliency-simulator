package com.portfolio.paymentnetworkauthorizer.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

import com.portfolio.paymentnetworkauthorizer.service.MockAuthNetworkClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ChaosEndpointTest {

  @Mock private MockAuthNetworkClient mockAuthNetworkClient;

  private ChaosEndpoint endpoint;

  @BeforeEach
  void setUp() {
    endpoint = new ChaosEndpoint(mockAuthNetworkClient);
  }

  @Test
  void failAuthForcesTheMockNetworkToFail() {
    endpoint.toggle("fail-auth");

    verify(mockAuthNetworkClient).setForcedFailure(true);
  }

  @Test
  void restoreAuthStopsForcingFailures() {
    endpoint.toggle("restore-auth");

    verify(mockAuthNetworkClient).setForcedFailure(false);
  }

  @Test
  void unknownActionIsRejected() {
    assertThatThrownBy(() -> endpoint.toggle("not-a-real-action"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void responseReportsTheStatusTransition() {
    String response = endpoint.toggle("fail-auth");

    assertThat(response).contains("fail-auth");
  }
}
