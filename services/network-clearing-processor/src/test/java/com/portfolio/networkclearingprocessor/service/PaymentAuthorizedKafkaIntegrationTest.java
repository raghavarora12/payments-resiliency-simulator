package com.portfolio.networkclearingprocessor.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.networkclearingprocessor.model.SettlementEntity;
import com.portfolio.networkclearingprocessor.model.SettlementStatus;
import com.portfolio.networkclearingprocessor.repository.SettlementRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * End-to-end proof (PLAN.md Phase 6) that a real {@code PaymentAuthorized} message published to a
 * region's Kafka topic - the same shape payment-network-authorizer's OutboxPublisher produces -
 * results in a settlement row via the real {@code PaymentAuthorizedListener} → {@link
 * ClearingService} → {@link SettlementPersistenceService} path, against a real Postgres and a real
 * Kafka broker rather than mocks. Consumption is asynchronous (a real {@code @KafkaListener}), so
 * the assertion polls rather than checking immediately after publish.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = "network-clearing-processor.mock-clearing-network.failure-rate=0.0")
@Testcontainers
class PaymentAuthorizedKafkaIntegrationTest {

  @Container
  private static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer("postgres:16-alpine").withDatabaseName("clearing_db");

  @Container private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:latest");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
  }

  @Autowired private SettlementRepository settlementRepository;

  @Test
  void aPublishedEventOnRegionATopicProducesAClearedSettlementWithTheCorrelationId() {
    String requestId = UUID.randomUUID().toString();
    String correlationId = UUID.randomUUID().toString();
    String payload =
        """
        {"schemaVersion":1,"eventType":"PaymentAuthorized","eventId":"%s",\
        "requestId":"%s","correlationId":"%s","region":"region-a","amount":25.00,\
        "authorizedAt":"2026-07-07T12:00:00Z"}\
        """
            .formatted(UUID.randomUUID(), requestId, correlationId);

    publish("payment-authorized.region-a", correlationId, correlationId, payload);

    Awaitility.await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(
            () -> {
              Optional<SettlementEntity> settlement =
                  settlementRepository.findByRequestId(requestId);
              assertThat(settlement).isPresent();
              assertThat(settlement.get().correlationId()).isEqualTo(correlationId);
              assertThat(settlement.get().region()).isEqualTo("region-a");
              assertThat(settlement.get().status()).isEqualTo(SettlementStatus.CLEARED);
            });
  }

  private void publish(String topic, String key, String correlationId, String payload) {
    Map<String, Object> producerProps =
        Map.of(
            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
            ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
            ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
    try (KafkaProducer<String, String> producer = new KafkaProducer<>(producerProps)) {
      ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, payload);
      record.headers().add("correlationId", correlationId.getBytes(StandardCharsets.UTF_8));
      producer.send(record).get(10, TimeUnit.SECONDS);
    } catch (Exception e) {
      throw new IllegalStateException("Failed to publish test PaymentAuthorized event", e);
    }
  }
}
