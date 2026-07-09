package com.portfolio.paymentnetworkauthorizer.service;

import com.portfolio.paymentnetworkauthorizer.exception.AuthorizationStoreUnavailableException;
import com.portfolio.paymentnetworkauthorizer.exception.MockAuthNetworkException;
import com.portfolio.paymentnetworkauthorizer.exception.PaymentNotFoundException;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizationResultEntity;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizationStatus;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeRequest;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeResponse;
import com.portfolio.paymentnetworkauthorizer.model.OutboxEntity;
import com.portfolio.paymentnetworkauthorizer.model.OutboxEventPayload;
import com.portfolio.paymentnetworkauthorizer.repository.AuthorizationResultRepository;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Implements the idempotent check-before-process flow (SPEC.md): a replayed {@code requestId}
 * returns the stored result directly, without invoking the mock auth network again. Kept separate
 * from {@link MockAuthNetworkClient} and {@link AuthorizationPersistenceService} so each one's
 * Resilience4j/{@code @Transactional} annotations are invoked through a real Spring proxy rather
 * than self-invoked (a no-op for AOP advice).
 */
@Service
public class AuthorizationService {

  private static final Logger log = LoggerFactory.getLogger(AuthorizationService.class);
  private static final int EVENT_SCHEMA_VERSION = 1;
  private static final String EVENT_TYPE = "PaymentAuthorized";

  private final AuthorizationResultRepository authorizationResultRepository;
  private final AuthorizationPersistenceService persistenceService;
  private final MockAuthNetworkClient mockAuthNetworkClient;
  private final ObjectMapper objectMapper;

  public AuthorizationService(
      AuthorizationResultRepository authorizationResultRepository,
      AuthorizationPersistenceService persistenceService,
      MockAuthNetworkClient mockAuthNetworkClient,
      ObjectMapper objectMapper) {
    this.authorizationResultRepository = authorizationResultRepository;
    this.persistenceService = persistenceService;
    this.mockAuthNetworkClient = mockAuthNetworkClient;
    this.objectMapper = objectMapper;
  }

  public AuthorizeResponse authorize(AuthorizeRequest request) {
    Optional<AuthorizationResultEntity> existing = findExisting(request.requestId());
    if (existing.isPresent()) {
      log.info(
          "Replaying stored authorization result for requestId={} correlationId={} (no"
              + " re-invocation of the mock auth network)",
          request.requestId(),
          request.correlationId());
      return toResponse(existing.get());
    }
    return processNewRequest(request);
  }

  public AuthorizeResponse getAuthorization(String requestId) {
    return findExisting(requestId)
        .map(this::toResponse)
        .orElseThrow(() -> new PaymentNotFoundException(requestId));
  }

  /**
   * The idempotency-check read every {@code authorize}/{@code getAuthorization} call starts with -
   * guarded the same way the write path in {@link #processNewRequest} already is, so a database
   * outage surfaces as the client-facing {@link AuthorizationStoreUnavailableException}/503 rather
   * than falling through to {@code GlobalExceptionHandler}'s generic 500 (this read previously had
   * no try/catch at all, unlike the write path a few lines below it).
   */
  private Optional<AuthorizationResultEntity> findExisting(String requestId) {
    try {
      return authorizationResultRepository.findByRequestId(requestId);
    } catch (DataAccessException e) {
      throw new AuthorizationStoreUnavailableException("Could not read authorization result", e);
    }
  }

  private AuthorizeResponse processNewRequest(AuthorizeRequest request) {
    AuthorizeResponse response;
    try {
      response = mockAuthNetworkClient.authorize(request);
    } catch (CallNotPermittedException | MockAuthNetworkException e) {
      throw new AuthorizationStoreUnavailableException("Mock auth network unavailable", e);
    }

    AuthorizationResultEntity resultEntity =
        new AuthorizationResultEntity(
            request.requestId(),
            response.result(),
            response.reason(),
            request.region(),
            response.timestamp());
    // PaymentDeclined is terminal - no outbox row, nothing downstream ever consumes it (SPEC.md).
    OutboxEntity outboxRow =
        response.result() == AuthorizationStatus.APPROVED
            ? buildOutboxRow(request, response)
            : null;

    try {
      persistenceService.persist(resultEntity, outboxRow);
    } catch (DataAccessException e) {
      throw new AuthorizationStoreUnavailableException("Could not persist authorization result", e);
    }
    log.info(
        "Authorized requestId={} correlationId={} region={} result={}",
        request.requestId(),
        request.correlationId(),
        request.region(),
        response.result());
    return response;
  }

  private OutboxEntity buildOutboxRow(AuthorizeRequest request, AuthorizeResponse response) {
    OutboxEventPayload payload =
        new OutboxEventPayload(
            EVENT_SCHEMA_VERSION,
            EVENT_TYPE,
            UUID.randomUUID().toString(),
            request.requestId(),
            request.correlationId(),
            request.region(),
            request.amount(),
            response.timestamp());
    return new OutboxEntity(
        EVENT_TYPE,
        objectMapper.writeValueAsString(payload),
        request.region(),
        request.correlationId());
  }

  private AuthorizeResponse toResponse(AuthorizationResultEntity entity) {
    return new AuthorizeResponse(entity.result(), entity.reason(), entity.authorizedAt());
  }
}
