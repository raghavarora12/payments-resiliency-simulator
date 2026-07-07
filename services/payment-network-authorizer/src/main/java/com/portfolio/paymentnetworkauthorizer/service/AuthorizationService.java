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
import java.util.UUID;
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
    return authorizationResultRepository
        .findByRequestId(request.requestId())
        .map(this::toResponse)
        .orElseGet(() -> processNewRequest(request));
  }

  public AuthorizeResponse getAuthorization(String requestId) {
    return authorizationResultRepository
        .findByRequestId(requestId)
        .map(this::toResponse)
        .orElseThrow(() -> new PaymentNotFoundException(requestId));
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
