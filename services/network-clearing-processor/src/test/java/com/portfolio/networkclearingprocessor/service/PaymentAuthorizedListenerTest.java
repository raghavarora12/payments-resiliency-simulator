package com.portfolio.networkclearingprocessor.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.portfolio.networkclearingprocessor.model.PaymentAuthorizedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.Acknowledgment;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class PaymentAuthorizedListenerTest {

  private static final String CORRELATION_ID = "9c858901-8a57-4791-81fe-4c455b099bc9";
  private static final String PAYLOAD =
      """
      {"schemaVersion":1,"eventType":"PaymentAuthorized","eventId":"eeeeeeee-5717-4562-b3fc-2c963f66afa6",\
      "requestId":"3fa85f64-5717-4562-b3fc-2c963f66afa6","correlationId":"9c858901-8a57-4791-81fe-4c455b099bc9",\
      "region":"region-a","amount":10.00,"authorizedAt":"2026-07-07T12:00:00Z"}\
      """;

  @Mock private ClearingService clearingService;
  @Mock private Acknowledgment acknowledgment;

  private PaymentAuthorizedListener listener;

  @BeforeEach
  void setUp() {
    listener = new PaymentAuthorizedListener(clearingService, JsonMapper.builder().build());
  }

  @Test
  void aSuccessfullyProcessedMessageIsAcknowledged() {
    listener.onMessage(PAYLOAD, CORRELATION_ID, acknowledgment);

    ArgumentCaptor<PaymentAuthorizedEvent> captor =
        ArgumentCaptor.forClass(PaymentAuthorizedEvent.class);
    verify(clearingService).process(captor.capture(), eq(CORRELATION_ID));
    verify(acknowledgment).acknowledge();
    org.assertj.core.api.Assertions.assertThat(captor.getValue().requestId())
        .isEqualTo("3fa85f64-5717-4562-b3fc-2c963f66afa6");
  }

  @Test
  void aProcessingFailurePropagatesAndIsNeverAcknowledged() {
    org.mockito.Mockito.doThrow(new RuntimeException("db unavailable"))
        .when(clearingService)
        .process(any(), any());

    assertThatThrownBy(() -> listener.onMessage(PAYLOAD, CORRELATION_ID, acknowledgment))
        .isInstanceOf(RuntimeException.class);

    verify(acknowledgment, never()).acknowledge();
  }

  @Test
  void malformedPayloadPropagatesAndIsNeverAcknowledged() {
    assertThatThrownBy(() -> listener.onMessage("not-json", CORRELATION_ID, acknowledgment))
        .isInstanceOf(RuntimeException.class);

    verify(acknowledgment, never()).acknowledge();
  }
}
