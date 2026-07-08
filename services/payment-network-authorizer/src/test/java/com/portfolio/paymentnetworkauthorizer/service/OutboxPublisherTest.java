package com.portfolio.paymentnetworkauthorizer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.portfolio.paymentnetworkauthorizer.model.OutboxEntity;
import com.portfolio.paymentnetworkauthorizer.repository.OutboxRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

  @Mock private OutboxRepository outboxRepository;
  @Mock private KafkaTemplate<String, String> kafkaTemplate;

  private OutboxPublisher publisher;

  @BeforeEach
  void setUp() {
    publisher = new OutboxPublisher(outboxRepository, kafkaTemplate, Duration.ofSeconds(5));
  }

  @Test
  void publishesToTheTopicMatchingTheRowsRegionAndMarksItPublished() {
    OutboxEntity row =
        new OutboxEntity(
            "PaymentAuthorized",
            "{\"amount\":10}",
            "region-a",
            "9c858901-8a57-4791-81fe-4c455b099bc9");
    setId(row, 1L);
    when(outboxRepository.findByPublishedFalseOrderByIdAsc()).thenReturn(List.of(row));
    when(kafkaTemplate.send(any(ProducerRecord.class)))
        .thenReturn(CompletableFuture.completedFuture(mockSendResult()));

    publisher.drain();

    ArgumentCaptor<ProducerRecord<String, String>> captor =
        ArgumentCaptor.forClass(ProducerRecord.class);
    verify(kafkaTemplate).send(captor.capture());
    ProducerRecord<String, String> sent = captor.getValue();
    assertThat(sent.topic()).isEqualTo("payment-authorized.region-a");
    assertThat(sent.key()).isEqualTo("9c858901-8a57-4791-81fe-4c455b099bc9");
    assertThat(sent.value()).isEqualTo("{\"amount\":10}");
    assertThat(sent.headers().lastHeader("correlationId").value())
        .isEqualTo("9c858901-8a57-4791-81fe-4c455b099bc9".getBytes(StandardCharsets.UTF_8));
    verify(outboxRepository).markPublished(1L);
  }

  @Test
  void routesRegionBRowsToTheRegionBTopic() {
    OutboxEntity row =
        new OutboxEntity(
            "PaymentAuthorized", "{}", "region-b", "9c858901-8a57-4791-81fe-4c455b099bc9");
    setId(row, 2L);
    when(outboxRepository.findByPublishedFalseOrderByIdAsc()).thenReturn(List.of(row));
    when(kafkaTemplate.send(any(ProducerRecord.class)))
        .thenReturn(CompletableFuture.completedFuture(mockSendResult()));

    publisher.drain();

    ArgumentCaptor<ProducerRecord<String, String>> captor =
        ArgumentCaptor.forClass(ProducerRecord.class);
    verify(kafkaTemplate).send(captor.capture());
    assertThat(captor.getValue().topic()).isEqualTo("payment-authorized.region-b");
  }

  @Test
  void leavesTheRowUnpublishedWhenTheSendFails() {
    OutboxEntity row =
        new OutboxEntity(
            "PaymentAuthorized", "{}", "region-a", "9c858901-8a57-4791-81fe-4c455b099bc9");
    setId(row, 3L);
    when(outboxRepository.findByPublishedFalseOrderByIdAsc()).thenReturn(List.of(row));
    when(kafkaTemplate.send(any(ProducerRecord.class)))
        .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker unavailable")));

    publisher.drain();

    verify(outboxRepository, never()).markPublished(any());
  }

  @SuppressWarnings("unchecked")
  private static SendResult<String, String> mockSendResult() {
    return org.mockito.Mockito.mock(SendResult.class);
  }

  private static void setId(OutboxEntity entity, Long id) {
    try {
      var field = OutboxEntity.class.getDeclaredField("id");
      field.setAccessible(true);
      field.set(entity, id);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(e);
    }
  }
}
