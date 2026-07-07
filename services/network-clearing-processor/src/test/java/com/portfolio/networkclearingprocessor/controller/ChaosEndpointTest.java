package com.portfolio.networkclearingprocessor.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

import com.portfolio.networkclearingprocessor.service.MockClearingNetworkClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ChaosEndpointTest {

  @Mock private MockClearingNetworkClient mockClearingNetworkClient;

  private ChaosEndpoint endpoint;

  @BeforeEach
  void setUp() {
    endpoint = new ChaosEndpoint(mockClearingNetworkClient);
  }

  @Test
  void failClearingForcesTheMockNetworkToFail() {
    endpoint.toggle("fail-clearing");

    verify(mockClearingNetworkClient).setForcedFailure(true);
  }

  @Test
  void restoreClearingStopsForcingFailures() {
    endpoint.toggle("restore-clearing");

    verify(mockClearingNetworkClient).setForcedFailure(false);
  }

  @Test
  void unknownActionIsRejected() {
    assertThatThrownBy(() -> endpoint.toggle("not-a-real-action"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void responseReportsTheStatusTransition() {
    String response = endpoint.toggle("fail-clearing");

    assertThat(response).contains("fail-clearing");
  }
}
