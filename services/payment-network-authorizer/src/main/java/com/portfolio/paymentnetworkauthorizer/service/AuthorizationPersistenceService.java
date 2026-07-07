package com.portfolio.paymentnetworkauthorizer.service;

import com.portfolio.paymentnetworkauthorizer.model.AuthorizationResultEntity;
import com.portfolio.paymentnetworkauthorizer.model.OutboxEntity;
import com.portfolio.paymentnetworkauthorizer.repository.AuthorizationResultRepository;
import com.portfolio.paymentnetworkauthorizer.repository.OutboxRepository;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes {@code authorization_result} and (for an APPROVED result) {@code outbox} together in one
 * transaction (SPEC.md's transactional outbox pattern), retried a few times for transient
 * reconnects (e.g. right as Postgres restarts). Kept as its own bean, separate from {@link
 * AuthorizationService}, so {@code @Transactional}/{@code @Retry} apply through a real Spring proxy
 * rather than being self-invoked (a no-op for AOP advice).
 */
@Service
public class AuthorizationPersistenceService {

  private final AuthorizationResultRepository authorizationResultRepository;
  private final OutboxRepository outboxRepository;

  public AuthorizationPersistenceService(
      AuthorizationResultRepository authorizationResultRepository,
      OutboxRepository outboxRepository) {
    this.authorizationResultRepository = authorizationResultRepository;
    this.outboxRepository = outboxRepository;
  }

  @Transactional
  @Retry(name = "authorizer-db")
  public void persist(AuthorizationResultEntity result, OutboxEntity outboxRow) {
    authorizationResultRepository.save(result);
    if (outboxRow != null) {
      outboxRepository.save(outboxRow);
    }
  }
}
