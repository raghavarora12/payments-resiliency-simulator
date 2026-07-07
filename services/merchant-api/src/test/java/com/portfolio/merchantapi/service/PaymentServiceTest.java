package com.portfolio.merchantapi.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.portfolio.merchantapi.exception.AuthorizationUnavailableException;
import com.portfolio.merchantapi.exception.PaymentNotFoundException;
import com.portfolio.merchantapi.model.AuthorizationStatus;
import com.portfolio.merchantapi.model.AuthorizeRequest;
import com.portfolio.merchantapi.model.AuthorizeResponse;
import com.portfolio.merchantapi.model.PaymentRequest;
import com.portfolio.merchantapi.model.PaymentResponse;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

  private static final String REQUEST_ID = "3fa85f64-5717-4562-b3fc-2c963f66afa6";
  private static final String REGION = "region-a";

  @Mock private IdempotencyService idempotencyService;
  @Mock private AuthorizerClient authorizerClient;

  private PaymentService paymentService;

  @BeforeEach
  void setUp() {
    paymentService = new PaymentService(idempotencyService, authorizerClient, REGION);
  }

  @Test
  void replayedRequestReturnsTheCachedResponseWithoutCallingTheAuthorizer() {
    PaymentRequest request = new PaymentRequest(new BigDecimal("10.00"), "tok_synthetic_4242");
    PaymentResponse cached =
        new PaymentResponse(
            REQUEST_ID, AuthorizationStatus.APPROVED, null, Instant.now(), "corr-1");
    when(idempotencyService.checkForReplay(REQUEST_ID, request)).thenReturn(Optional.of(cached));

    PaymentResponse result = paymentService.createPayment(request, REQUEST_ID, "corr-1");

    assertThat(result).isEqualTo(cached);
    verify(authorizerClient, never()).authorize(any());
  }

  @Test
  void newRequestCallsTheAuthorizerAndStoresTheResult() {
    PaymentRequest request = new PaymentRequest(new BigDecimal("10.00"), "tok_synthetic_4242");
    when(idempotencyService.checkForReplay(REQUEST_ID, request)).thenReturn(Optional.empty());
    Instant timestamp = Instant.parse("2026-07-07T12:00:00Z");
    when(authorizerClient.authorize(any(AuthorizeRequest.class)))
        .thenReturn(new AuthorizeResponse(AuthorizationStatus.APPROVED, null, timestamp));

    PaymentResponse result = paymentService.createPayment(request, REQUEST_ID, "corr-1");

    assertThat(result)
        .isEqualTo(
            new PaymentResponse(
                REQUEST_ID, AuthorizationStatus.APPROVED, null, timestamp, "corr-1"));
    verify(idempotencyService).store(REQUEST_ID, request, result);
  }

  @Test
  void getPaymentMapsTheAuthorizerLookupToAPaymentResponse() {
    Instant timestamp = Instant.parse("2026-07-07T12:00:00Z");
    when(authorizerClient.getAuthorization(REQUEST_ID))
        .thenReturn(
            new AuthorizeResponse(
                AuthorizationStatus.DECLINED, "MOCK_NETWORK_DECLINED", timestamp));

    PaymentResponse result = paymentService.getPayment(REQUEST_ID, "corr-1");

    assertThat(result)
        .isEqualTo(
            new PaymentResponse(
                REQUEST_ID,
                AuthorizationStatus.DECLINED,
                "MOCK_NETWORK_DECLINED",
                timestamp,
                "corr-1"));
  }

  @Test
  void getPaymentPropagatesNotFoundAsIs() {
    when(authorizerClient.getAuthorization(REQUEST_ID))
        .thenThrow(new PaymentNotFoundException(REQUEST_ID));

    assertThatThrownBy(() -> paymentService.getPayment(REQUEST_ID, "corr-1"))
        .isInstanceOf(PaymentNotFoundException.class);
  }

  @Test
  void openCircuitBreakerTranslatesToAuthorizationUnavailable() {
    PaymentRequest request = new PaymentRequest(new BigDecimal("10.00"), "tok_synthetic_4242");
    when(idempotencyService.checkForReplay(REQUEST_ID, request)).thenReturn(Optional.empty());
    CircuitBreaker circuitBreaker = CircuitBreaker.ofDefaults("authorizer");
    when(authorizerClient.authorize(any(AuthorizeRequest.class)))
        .thenThrow(CallNotPermittedException.createCallNotPermittedException(circuitBreaker));

    assertThatThrownBy(() -> paymentService.createPayment(request, REQUEST_ID, "corr-1"))
        .isInstanceOf(AuthorizationUnavailableException.class);
  }
}
