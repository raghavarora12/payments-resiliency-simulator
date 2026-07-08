package com.portfolio.paymentnetworkauthorizer.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.paymentnetworkauthorizer.model.AuthorizeRequest;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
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
 * End-to-end proof (PLAN.md Phase 5e) that an APPROVED authorization actually lands on the correct
 * region's Kafka topic with the {@code correlationId} header set, against a real Postgres and a
 * real Kafka broker rather than mocks - {@link AuthorizationServiceTest} and {@link
 * OutboxPublisherTest} already cover the same routing/header logic in isolation with mocked
 * repositories/{@code KafkaTemplate}. Deliberately calls {@link OutboxPublisher#drain()} directly
 * instead of waiting on its {@code @Scheduled} cadence, so the test isn't racing a timer.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = {
      // Only the explicit drain() call below should publish - a live scheduled poll racing it
      // would just be redundant, not wrong, but pinning it out keeps the test deterministic.
      "payment-network-authorizer.outbox.poll-interval=999999999",
      "payment-network-authorizer.mock-auth-network.failure-rate=0.0",
      "payment-network-authorizer.mock-auth-network.decline-rate=0.0"
    })
@Testcontainers
class OutboxKafkaIntegrationTest {

  @Container
  private static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer("postgres:16-alpine").withDatabaseName("authorizer_db");

  @Container private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:latest");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
  }

  @Autowired private AuthorizationService authorizationService;
  @Autowired private OutboxPublisher outboxPublisher;

  @Test
  void approvedAuthorizationIsPublishedToItsRegionTopicWithTheCorrelationIdHeader() {
    String requestId = UUID.randomUUID().toString();
    String correlationId = UUID.randomUUID().toString();
    AuthorizeRequest request =
        new AuthorizeRequest(
            new BigDecimal("25.00"), "tok_synthetic_4242", requestId, "region-b", correlationId);

    authorizationService.authorize(request);
    outboxPublisher.drain();

    ConsumerRecord<String, String> record = consumeOne("payment-authorized.region-b");

    assertThat(record.key()).isEqualTo(correlationId);
    assertThat(record.value()).contains(requestId).contains("region-b");
    assertThat(record.headers().lastHeader("correlationId").value())
        .isEqualTo(correlationId.getBytes(StandardCharsets.UTF_8));
  }

  private ConsumerRecord<String, String> consumeOne(String topic) {
    Map<String, Object> consumerProps =
        Map.of(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
            KAFKA.getBootstrapServers(),
            ConsumerConfig.GROUP_ID_CONFIG,
            "outbox-kafka-integration-test",
            ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
            "earliest",
            ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
            StringDeserializer.class,
            ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
            StringDeserializer.class);
    try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProps)) {
      consumer.subscribe(List.of(topic));
      ConsumerRecords<String, String> records = consumer.poll(Duration.ofSeconds(15));
      assertThat(records.count()).as("records on %s", topic).isEqualTo(1);
      return records.iterator().next();
    }
  }
}
