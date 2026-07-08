package com.portfolio.paymentnetworkauthorizer.service;

import com.portfolio.paymentnetworkauthorizer.model.OutboxEntity;
import com.portfolio.paymentnetworkauthorizer.repository.OutboxRepository;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Drains unpublished {@code outbox} rows onto the matching region's Kafka topic (PLAN.md D3: {@code
 * payment-authorized.<region>}), forwarding {@code correlation_id} as a message header so
 * network-clearing-processor can read it without deserializing the value first (SPEC.md). A row is
 * marked published only after a successful send - on failure it's left alone and picked up again on
 * the next poll, so a Kafka outage (chaos.sh --fail-kafka) grows the backlog instead of losing
 * events.
 *
 * <p>Not annotated {@code @Transactional} itself: each row's Kafka send is a blocking network call,
 * and holding a DB transaction open across N of those (one per unpublished row) would tie up a
 * connection from the pool for no reason - {@link OutboxRepository#markPublished} is its own short
 * transaction per row instead.
 */
@Component
public class OutboxPublisher {

  private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
  private static final String CORRELATION_ID_HEADER = "correlationId";

  private final OutboxRepository outboxRepository;
  private final KafkaTemplate<String, String> kafkaTemplate;
  private final long sendTimeoutMillis;

  public OutboxPublisher(
      OutboxRepository outboxRepository,
      KafkaTemplate<String, String> kafkaTemplate,
      @Value("${payment-network-authorizer.outbox.send-timeout:5s}")
          java.time.Duration sendTimeout) {
    this.outboxRepository = outboxRepository;
    this.kafkaTemplate = kafkaTemplate;
    this.sendTimeoutMillis = sendTimeout.toMillis();
  }

  @Scheduled(fixedDelayString = "${payment-network-authorizer.outbox.poll-interval:1500}")
  public void drain() {
    for (OutboxEntity row : outboxRepository.findByPublishedFalseOrderByIdAsc()) {
      publish(row);
    }
  }

  private void publish(OutboxEntity row) {
    String topic = "payment-authorized." + row.region();
    ProducerRecord<String, String> record =
        new ProducerRecord<>(topic, row.correlationId(), row.payload());
    record
        .headers()
        .add(CORRELATION_ID_HEADER, row.correlationId().getBytes(StandardCharsets.UTF_8));
    try {
      kafkaTemplate.send(record).get(sendTimeoutMillis, TimeUnit.MILLISECONDS);
      outboxRepository.markPublished(row.id());
      log.info(
          "Published outbox row {} to {} correlationId={}", row.id(), topic, row.correlationId());
    } catch (Exception e) {
      log.error(
          "Failed to publish outbox row {} to {} - will retry on the next poll",
          row.id(),
          topic,
          e);
    }
  }
}
