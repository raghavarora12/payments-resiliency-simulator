package com.portfolio.paymentnetworkauthorizer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.portfolio.paymentnetworkauthorizer.model.AuthorizationResultEntity;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizationStatus;
import com.portfolio.paymentnetworkauthorizer.model.OutboxEntity;
import com.portfolio.paymentnetworkauthorizer.repository.AuthorizationResultRepository;
import com.portfolio.paymentnetworkauthorizer.repository.OutboxRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Proves {@link AuthorizationPersistenceService#persist} is actually atomic against a real Postgres
 * (PLAN.md Phase 5e's "outbox-write-in-one-transaction test") - {@link
 * AuthorizationPersistenceServiceTest} already covers, with mocks, that both {@code save()} calls
 * happen, but a mock can't prove that a failure on one row rolls back the other. Scheduling is
 * pushed out to effectively never (a huge poll-interval) so {@link OutboxPublisher} doesn't reach
 * for Kafka during this Postgres-only test.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = "payment-network-authorizer.outbox.poll-interval=999999999")
@Testcontainers
class AuthorizationPersistenceServiceIntegrationTest {

  @Container
  private static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer("postgres:16-alpine").withDatabaseName("authorizer_db");

  @DynamicPropertySource
  static void datasourceProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private AuthorizationPersistenceService service;
  @Autowired private AuthorizationResultRepository authorizationResultRepository;
  @Autowired private OutboxRepository outboxRepository;

  @Test
  void persistsTheResultAndOutboxRowTogetherInOneTransaction() {
    String requestId = UUID.randomUUID().toString();
    String correlationId = UUID.randomUUID().toString();
    AuthorizationResultEntity result =
        new AuthorizationResultEntity(
            requestId, AuthorizationStatus.APPROVED, null, "region-a", Instant.now());
    OutboxEntity outboxRow =
        new OutboxEntity("PaymentAuthorized", "{\"amount\":10}", "region-a", correlationId);

    service.persist(result, outboxRow);

    assertThat(authorizationResultRepository.findByRequestId(requestId)).isPresent();
    assertThat(outboxRepository.findByPublishedFalseOrderByIdAsc())
        .extracting(OutboxEntity::correlationId)
        .contains(correlationId);
  }

  @Test
  void aConstraintViolationOnTheResultRowRollsBackTheOutboxRowToo() {
    String requestId = UUID.randomUUID().toString();
    service.persist(
        new AuthorizationResultEntity(
            requestId, AuthorizationStatus.APPROVED, null, "region-a", Instant.now()),
        null);

    // Re-persisting the same requestId violates authorization_result's unique index (PLAN.md D8) -
    // the outbox row in the same call must never land despite being individually valid.
    String orphanedCorrelationId = UUID.randomUUID().toString();
    AuthorizationResultEntity duplicate =
        new AuthorizationResultEntity(
            requestId, AuthorizationStatus.APPROVED, null, "region-a", Instant.now());
    OutboxEntity outboxRow =
        new OutboxEntity("PaymentAuthorized", "{\"amount\":10}", "region-a", orphanedCorrelationId);

    assertThatThrownBy(() -> service.persist(duplicate, outboxRow))
        .isInstanceOf(DataAccessException.class);

    assertThat(outboxRepository.findByPublishedFalseOrderByIdAsc())
        .extracting(OutboxEntity::correlationId)
        .doesNotContain(orphanedCorrelationId);
  }
}
