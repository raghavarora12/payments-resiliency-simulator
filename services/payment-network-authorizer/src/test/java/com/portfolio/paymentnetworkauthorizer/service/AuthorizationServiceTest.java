package com.portfolio.paymentnetworkauthorizer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.portfolio.paymentnetworkauthorizer.exception.AuthorizationStoreUnavailableException;
import com.portfolio.paymentnetworkauthorizer.exception.MockAuthNetworkException;
import com.portfolio.paymentnetworkauthorizer.exception.PaymentNotFoundException;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizationResultEntity;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizationStatus;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeRequest;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeResponse;
import com.portfolio.paymentnetworkauthorizer.model.OutboxEntity;
import com.portfolio.paymentnetworkauthorizer.repository.AuthorizationResultRepository;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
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
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class AuthorizationServiceTest {

  private static final String REQUEST_ID = "3fa85f64-5717-4562-b3fc-2c963f66afa6";
  private static final AuthorizeRequest REQUEST =
      new AuthorizeRequest(
          new BigDecimal("10.00"),
          "tok_synthetic_4242",
          REQUEST_ID,
          "region-a",
          "9c858901-8a57-4791-81fe-4c455b099bc9");

  @Mock private AuthorizationResultRepository authorizationResultRepository;
  @Mock private AuthorizationPersistenceService persistenceService;
  @Mock private MockAuthNetworkClient mockAuthNetworkClient;

  private AuthorizationService service;

  @BeforeEach
  void setUp() {
    service =
        new AuthorizationService(
            authorizationResultRepository,
            persistenceService,
            mockAuthNetworkClient,
            JsonMapper.builder().build());
  }

  @Test
  void firstTimeRequestCallsTheMockNetworkAndPersistsAnOutboxRowWhenApproved() {
    when(authorizationResultRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
    Instant timestamp = Instant.parse("2026-07-07T12:00:00Z");
    when(mockAuthNetworkClient.authorize(REQUEST))
        .thenReturn(new AuthorizeResponse(AuthorizationStatus.APPROVED, null, timestamp));

    AuthorizeResponse result = service.authorize(REQUEST);

    assertThat(result)
        .isEqualTo(new AuthorizeResponse(AuthorizationStatus.APPROVED, null, timestamp));
    ArgumentCaptor<AuthorizationResultEntity> resultCaptor =
        ArgumentCaptor.forClass(AuthorizationResultEntity.class);
    ArgumentCaptor<OutboxEntity> outboxCaptor = ArgumentCaptor.forClass(OutboxEntity.class);
    verify(persistenceService).persist(resultCaptor.capture(), outboxCaptor.capture());
    assertThat(resultCaptor.getValue().requestId()).isEqualTo(REQUEST_ID);
    assertThat(resultCaptor.getValue().result()).isEqualTo(AuthorizationStatus.APPROVED);
    assertThat(outboxCaptor.getValue().eventType()).isEqualTo("PaymentAuthorized");
    assertThat(outboxCaptor.getValue().payload()).contains(REQUEST_ID).contains("region-a");
  }

  @Test
  void declinedResultIsPersistedWithoutAnOutboxRow() {
    when(authorizationResultRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
    when(mockAuthNetworkClient.authorize(REQUEST))
        .thenReturn(
            new AuthorizeResponse(
                AuthorizationStatus.DECLINED, "MOCK_NETWORK_DECLINED", Instant.now()));

    service.authorize(REQUEST);

    verify(persistenceService).persist(any(AuthorizationResultEntity.class), isNull());
  }

  @Test
  void replayedRequestReturnsTheStoredResultWithoutCallingTheMockNetworkAgain() {
    AuthorizationResultEntity stored =
        new AuthorizationResultEntity(
            REQUEST_ID, AuthorizationStatus.APPROVED, null, "region-a", Instant.now());
    when(authorizationResultRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.of(stored));

    service.authorize(REQUEST);

    verify(mockAuthNetworkClient, never()).authorize(any());
    verify(persistenceService, never()).persist(any(), any());
  }

  @Test
  void getAuthorizationReturnsTheStoredResult() {
    AuthorizationResultEntity stored =
        new AuthorizationResultEntity(
            REQUEST_ID,
            AuthorizationStatus.DECLINED,
            "MOCK_NETWORK_DECLINED",
            "region-a",
            Instant.now());
    when(authorizationResultRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.of(stored));

    AuthorizeResponse response = service.getAuthorization(REQUEST_ID);

    assertThat(response.result()).isEqualTo(AuthorizationStatus.DECLINED);
    assertThat(response.reason()).isEqualTo("MOCK_NETWORK_DECLINED");
  }

  @Test
  void getAuthorizationThrowsNotFoundWhenNoResultIsStored() {
    when(authorizationResultRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.getAuthorization(REQUEST_ID))
        .isInstanceOf(PaymentNotFoundException.class);
  }

  @Test
  void openCircuitBreakerTranslatesToAuthorizationStoreUnavailable() {
    when(authorizationResultRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
    CircuitBreaker circuitBreaker = CircuitBreaker.ofDefaults("mock-auth-network");
    when(mockAuthNetworkClient.authorize(REQUEST))
        .thenThrow(CallNotPermittedException.createCallNotPermittedException(circuitBreaker));

    assertThatThrownBy(() -> service.authorize(REQUEST))
        .isInstanceOf(AuthorizationStoreUnavailableException.class);
  }

  @Test
  void mockNetworkFailureTranslatesToAuthorizationStoreUnavailable() {
    when(authorizationResultRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
    when(mockAuthNetworkClient.authorize(REQUEST))
        .thenThrow(new MockAuthNetworkException("simulated failure"));

    assertThatThrownBy(() -> service.authorize(REQUEST))
        .isInstanceOf(AuthorizationStoreUnavailableException.class);
  }

  @Test
  void sustainedPersistenceFailureTranslatesToAuthorizationStoreUnavailable() {
    when(authorizationResultRepository.findByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
    when(mockAuthNetworkClient.authorize(REQUEST))
        .thenReturn(new AuthorizeResponse(AuthorizationStatus.APPROVED, null, Instant.now()));
    org.mockito.Mockito.doThrow(new QueryTimeoutException("db unavailable"))
        .when(persistenceService)
        .persist(any(), any());

    assertThatThrownBy(() -> service.authorize(REQUEST))
        .isInstanceOf(AuthorizationStoreUnavailableException.class);
  }
}
