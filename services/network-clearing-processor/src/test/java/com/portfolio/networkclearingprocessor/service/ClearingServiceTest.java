package com.portfolio.networkclearingprocessor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.portfolio.networkclearingprocessor.exception.MockClearingNetworkException;
import com.portfolio.networkclearingprocessor.exception.SettlementNotFoundException;
import com.portfolio.networkclearingprocessor.exception.SettlementStoreUnavailableException;
import com.portfolio.networkclearingprocessor.model.PaymentAuthorizedEvent;
import com.portfolio.networkclearingprocessor.model.SettlementEntity;
import com.portfolio.networkclearingprocessor.model.SettlementStatus;
import com.portfolio.networkclearingprocessor.repository.SettlementRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;

@ExtendWith(MockitoExtension.class)
class ClearingServiceTest {

  private static final String REQUEST_ID = "3fa85f64-5717-4562-b3fc-2c963f66afa6";
  private static final String CORRELATION_ID = "9c858901-8a57-4791-81fe-4c455b099bc9";
  private static final PaymentAuthorizedEvent EVENT =
      new PaymentAuthorizedEvent(
          1,
          "PaymentAuthorized",
          "eeeeeeee-5717-4562-b3fc-2c963f66afa6",
          REQUEST_ID,
          CORRELATION_ID,
          "region-a",
          new BigDecimal("10.00"),
          Instant.parse("2026-07-07T12:00:00Z"));

  @Mock private SettlementRepository settlementRepository;
  @Mock private SettlementPersistenceService persistenceService;
  @Mock private MockClearingNetworkClient mockClearingNetworkClient;

  private ClearingService service;

  @BeforeEach
  void setUp() {
    service =
        new ClearingService(settlementRepository, persistenceService, mockClearingNetworkClient);
  }

  @Test
  void successfulClearPersistsACLEAREDSettlement() {
    when(settlementRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());

    service.process(EVENT, CORRELATION_ID);

    ArgumentCaptor<SettlementEntity> captor = ArgumentCaptor.forClass(SettlementEntity.class);
    verify(persistenceService).persist(captor.capture());
    SettlementEntity persisted = captor.getValue();
    assertThat(persisted.requestId()).isEqualTo(REQUEST_ID);
    assertThat(persisted.correlationId()).isEqualTo(CORRELATION_ID);
    assertThat(persisted.region()).isEqualTo("region-a");
    assertThat(persisted.status()).isEqualTo(SettlementStatus.CLEARED);
    assertThat(persisted.reason()).isNull();
  }

  @Test
  void exhaustedMockNetworkRetriesResultInAFAILEDSettlementNotAnException() {
    when(settlementRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
    org.mockito.Mockito.doThrow(new MockClearingNetworkException("simulated failure"))
        .when(mockClearingNetworkClient)
        .clear(EVENT);

    service.process(EVENT, CORRELATION_ID);

    ArgumentCaptor<SettlementEntity> captor = ArgumentCaptor.forClass(SettlementEntity.class);
    verify(persistenceService).persist(captor.capture());
    assertThat(captor.getValue().status()).isEqualTo(SettlementStatus.FAILED);
    assertThat(captor.getValue().reason()).isNotBlank();
  }

  @Test
  void duplicateDeliveryOfAnAlreadySettledRequestSkipsReprocessing() {
    SettlementEntity existing =
        new SettlementEntity(
            REQUEST_ID,
            CORRELATION_ID,
            "region-a",
            new BigDecimal("10.00"),
            SettlementStatus.CLEARED,
            null,
            Instant.now(),
            Instant.now());
    when(settlementRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.of(existing));

    service.process(EVENT, CORRELATION_ID);

    verify(mockClearingNetworkClient, never()).clear(any());
    verify(persistenceService, never()).persist(any());
  }

  @Test
  void aPersistenceFailurePropagatesRatherThanBeingSwallowed() {
    when(settlementRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
    org.mockito.Mockito.doThrow(new QueryTimeoutException("db unavailable"))
        .when(persistenceService)
        .persist(any());

    assertThatThrownBy(() -> service.process(EVENT, CORRELATION_ID))
        .isInstanceOf(QueryTimeoutException.class);
  }

  @Test
  void getSettlementReturnsTheStoredResult() {
    SettlementEntity stored =
        new SettlementEntity(
            REQUEST_ID,
            CORRELATION_ID,
            "region-a",
            new BigDecimal("10.00"),
            SettlementStatus.CLEARED,
            null,
            Instant.now(),
            Instant.now());
    when(settlementRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.of(stored));

    assertThat(service.getSettlement(REQUEST_ID)).isEqualTo(stored);
  }

  @Test
  void getSettlementThrowsNotFoundWhenNoSettlementExists() {
    when(settlementRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.getSettlement(REQUEST_ID))
        .isInstanceOf(SettlementNotFoundException.class);
  }

  @Test
  void getSettlementTranslatesAPersistenceFailureToStoreUnavailable() {
    when(settlementRepository.findByRequestId(REQUEST_ID))
        .thenThrow(new QueryTimeoutException("db unavailable"));

    assertThatThrownBy(() -> service.getSettlement(REQUEST_ID))
        .isInstanceOf(SettlementStoreUnavailableException.class);
  }

  @Test
  void getAllSettlementsReturnsEveryStoredRow() {
    SettlementEntity stored =
        new SettlementEntity(
            REQUEST_ID,
            CORRELATION_ID,
            "region-a",
            new BigDecimal("10.00"),
            SettlementStatus.CLEARED,
            null,
            Instant.now(),
            Instant.now());
    when(settlementRepository.findAll()).thenReturn(java.util.List.of(stored));

    assertThat(service.getAllSettlements()).containsExactly(stored);
  }

  @Test
  void getAllSettlementsTranslatesAPersistenceFailureToStoreUnavailable() {
    when(settlementRepository.findAll()).thenThrow(new QueryTimeoutException("db unavailable"));

    assertThatThrownBy(() -> service.getAllSettlements())
        .isInstanceOf(SettlementStoreUnavailableException.class);
  }
}
