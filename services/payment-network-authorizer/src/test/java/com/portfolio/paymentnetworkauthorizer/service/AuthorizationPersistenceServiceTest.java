package com.portfolio.paymentnetworkauthorizer.service;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.portfolio.paymentnetworkauthorizer.model.AuthorizationResultEntity;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizationStatus;
import com.portfolio.paymentnetworkauthorizer.model.OutboxEntity;
import com.portfolio.paymentnetworkauthorizer.repository.AuthorizationResultRepository;
import com.portfolio.paymentnetworkauthorizer.repository.OutboxRepository;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AuthorizationPersistenceServiceTest {

  @Mock private AuthorizationResultRepository authorizationResultRepository;
  @Mock private OutboxRepository outboxRepository;

  private AuthorizationPersistenceService service;

  @BeforeEach
  void setUp() {
    service = new AuthorizationPersistenceService(authorizationResultRepository, outboxRepository);
  }

  @Test
  void savesBothRowsWhenAnOutboxRowIsGiven() {
    AuthorizationResultEntity result =
        new AuthorizationResultEntity(
            "3fa85f64-5717-4562-b3fc-2c963f66afa6",
            AuthorizationStatus.APPROVED,
            null,
            "region-a",
            Instant.now());
    OutboxEntity outboxRow =
        new OutboxEntity(
            "PaymentAuthorized", "{}", "region-a", "9c858901-8a57-4791-81fe-4c455b099bc9");

    service.persist(result, outboxRow);

    verify(authorizationResultRepository).save(result);
    verify(outboxRepository).save(outboxRow);
  }

  @Test
  void savesOnlyTheResultWhenNoOutboxRowIsGiven() {
    AuthorizationResultEntity result =
        new AuthorizationResultEntity(
            "3fa85f64-5717-4562-b3fc-2c963f66afa6",
            AuthorizationStatus.DECLINED,
            "MOCK_NETWORK_DECLINED",
            "region-a",
            Instant.now());

    service.persist(result, null);

    verify(authorizationResultRepository).save(result);
    verify(outboxRepository, never()).save(org.mockito.ArgumentMatchers.any());
  }
}
