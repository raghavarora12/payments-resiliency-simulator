package com.portfolio.networkclearingprocessor.service;

import com.portfolio.networkclearingprocessor.model.SettlementEntity;
import com.portfolio.networkclearingprocessor.repository.SettlementRepository;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the {@code settlement} row, retried a few times for transient reconnects (e.g. right as
 * Postgres restarts) - not a substitute for {@code chaos.sh --fail-db}'s
 * fail-fast/pause-consumption requirement (SPEC.md), which {@code PaymentAuthorizedListener} covers
 * by letting a sustained failure here propagate uncaught so the Kafka offset is never committed.
 * Kept as its own bean, separate from {@link ClearingService}, so
 * {@code @Transactional}/{@code @Retry} apply through a real Spring proxy rather than being
 * self-invoked (a no-op for AOP advice) - same pattern as payment-network-authorizer's {@code
 * AuthorizationPersistenceService}.
 */
@Service
public class SettlementPersistenceService {

  private final SettlementRepository settlementRepository;

  public SettlementPersistenceService(SettlementRepository settlementRepository) {
    this.settlementRepository = settlementRepository;
  }

  @Transactional
  @Retry(name = "clearing-db")
  public void persist(SettlementEntity settlement) {
    settlementRepository.save(settlement);
  }
}
