package com.portfolio.networkclearingprocessor.service;

import com.portfolio.networkclearingprocessor.exception.MockClearingNetworkException;
import com.portfolio.networkclearingprocessor.exception.SettlementNotFoundException;
import com.portfolio.networkclearingprocessor.exception.SettlementStoreUnavailableException;
import com.portfolio.networkclearingprocessor.model.PaymentAuthorizedEvent;
import com.portfolio.networkclearingprocessor.model.SettlementEntity;
import com.portfolio.networkclearingprocessor.model.SettlementStatus;
import com.portfolio.networkclearingprocessor.repository.SettlementRepository;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * Implements the redelivery-safe clearing flow (SPEC.md): a {@code requestId} already settled is
 * skipped rather than reprocessed, so a message redelivered after a crash between the settlement
 * write and the Kafka offset commit doesn't double-clear a payment. A mock-network failure that
 * survives {@code MockClearingNetworkClient}'s {@code @Retry} is recorded as a {@code FAILED}
 * settlement (PLAN.md D11) rather than thrown further - only a genuine persistence failure
 * propagates uncaught, since {@code PaymentAuthorizedListener} relies on that to avoid
 * acknowledging the record during a database outage.
 */
@Service
public class ClearingService {

  private static final Logger log = LoggerFactory.getLogger(ClearingService.class);
  private static final String MOCK_NETWORK_FAILURE_REASON = "MOCK_CLEARING_NETWORK_FAILED";

  private final SettlementRepository settlementRepository;
  private final SettlementPersistenceService persistenceService;
  private final MockClearingNetworkClient mockClearingNetworkClient;

  public ClearingService(
      SettlementRepository settlementRepository,
      SettlementPersistenceService persistenceService,
      MockClearingNetworkClient mockClearingNetworkClient) {
    this.settlementRepository = settlementRepository;
    this.persistenceService = persistenceService;
    this.mockClearingNetworkClient = mockClearingNetworkClient;
  }

  public void process(PaymentAuthorizedEvent event, String correlationId) {
    if (settlementRepository.findByRequestId(event.requestId()).isPresent()) {
      log.info(
          "Skipping already-settled requestId={} correlationId={} (redelivered message)",
          event.requestId(),
          correlationId);
      return;
    }

    SettlementStatus status;
    String reason;
    try {
      mockClearingNetworkClient.clear(event);
      status = SettlementStatus.CLEARED;
      reason = null;
      log.info(
          "Cleared requestId={} correlationId={} region={}",
          event.requestId(),
          correlationId,
          event.region());
    } catch (MockClearingNetworkException e) {
      log.warn(
          "Clearing failed after retries for requestId={} correlationId={} - recording FAILED settlement",
          event.requestId(),
          correlationId,
          e);
      status = SettlementStatus.FAILED;
      reason = MOCK_NETWORK_FAILURE_REASON;
    }

    SettlementEntity settlement =
        new SettlementEntity(
            event.requestId(),
            correlationId,
            event.region(),
            event.amount(),
            status,
            reason,
            event.authorizedAt(),
            Instant.now());
    persistenceService.persist(settlement);
  }

  public SettlementEntity getSettlement(String requestId) {
    try {
      return settlementRepository
          .findByRequestId(requestId)
          .orElseThrow(() -> new SettlementNotFoundException(requestId));
    } catch (DataAccessException e) {
      throw new SettlementStoreUnavailableException("Could not read settlement store", e);
    }
  }

  public List<SettlementEntity> getAllSettlements() {
    try {
      return settlementRepository.findAll();
    } catch (DataAccessException e) {
      throw new SettlementStoreUnavailableException("Could not read settlement store", e);
    }
  }
}
