package com.portfolio.networkclearingprocessor.service;

import com.portfolio.networkclearingprocessor.model.PaymentAuthorizedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Consumes {@code PaymentAuthorized} off both region topics (PLAN.md D3) into a single consumer
 * group - one payment lands on exactly one region's topic, so there's no cross-region ordering
 * concern in sharing a group across both. Reads {@code correlationId} from the Kafka message header
 * rather than only the deserialized payload (SPEC.md), so it's available for logging even if
 * deserialization itself is what fails.
 *
 * <p>Deliberately does not catch/swallow a failure from {@link ClearingService#process}: manual ack
 * mode ({@code KafkaConsumerConfig}) means {@link Acknowledgment#acknowledge()} is only called on
 * success, and the container's infinite-backoff error handler relies on the exception propagating
 * uncaught to seek back and retry rather than skip the record - that's what makes a database outage
 * pause consumption instead of losing the event (SPEC.md).
 */
@Component
public class PaymentAuthorizedListener {

  private static final Logger log = LoggerFactory.getLogger(PaymentAuthorizedListener.class);
  static final String TOPIC_REGION_A = "payment-authorized.region-a";
  static final String TOPIC_REGION_B = "payment-authorized.region-b";

  private final ClearingService clearingService;
  private final ObjectMapper objectMapper;

  public PaymentAuthorizedListener(ClearingService clearingService, ObjectMapper objectMapper) {
    this.clearingService = clearingService;
    this.objectMapper = objectMapper;
  }

  @KafkaListener(topics = {TOPIC_REGION_A, TOPIC_REGION_B})
  public void onMessage(
      String payload,
      @Header("correlationId") String correlationId,
      Acknowledgment acknowledgment) {
    try {
      PaymentAuthorizedEvent event = objectMapper.readValue(payload, PaymentAuthorizedEvent.class);
      clearingService.process(event, correlationId);
      acknowledgment.acknowledge();
    } catch (RuntimeException e) {
      log.error(
          "Failed to process PaymentAuthorized correlationId={} - not acknowledging, will be"
              + " redelivered",
          correlationId,
          e);
      throw e;
    }
  }
}
