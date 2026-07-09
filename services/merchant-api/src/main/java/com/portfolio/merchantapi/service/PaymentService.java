package com.portfolio.merchantapi.service;

import com.portfolio.merchantapi.exception.AuthorizationUnavailableException;
import com.portfolio.merchantapi.model.AuthorizeRequest;
import com.portfolio.merchantapi.model.AuthorizeResponse;
import com.portfolio.merchantapi.model.PaymentRequest;
import com.portfolio.merchantapi.model.PaymentResponse;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Orchestrates {@code POST /payments} and {@code GET /payments/{id}}: checks/records idempotency
 * via {@link IdempotencyService} and delegates authorization to {@link AuthorizerClient}. Kept
 * separate from {@link AuthorizerClient} so the latter's Resilience4j annotations are invoked
 * through a real Spring proxy rather than self-invoked (a no-op for AOP advice).
 */
@Service
public class PaymentService {

  private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

  private final IdempotencyService idempotencyService;
  private final AuthorizerClient authorizerClient;
  private final String region;

  public PaymentService(
      IdempotencyService idempotencyService,
      AuthorizerClient authorizerClient,
      @Value("${merchant-api.region}") String region) {
    this.idempotencyService = idempotencyService;
    this.authorizerClient = authorizerClient;
    this.region = region;
  }

  public PaymentResponse createPayment(
      PaymentRequest request, String requestId, String correlationId) {
    Optional<PaymentResponse> replay = idempotencyService.checkForReplay(requestId, request);
    if (replay.isPresent()) {
      log.info(
          "Replaying cached result for requestId={} correlationId={}", requestId, correlationId);
      return replay.get();
    }

    AuthorizeRequest authorizeRequest =
        new AuthorizeRequest(
            request.amount(), request.cardToken(), requestId, region, correlationId);
    AuthorizeResponse authorizeResponse = call(() -> authorizerClient.authorize(authorizeRequest));

    PaymentResponse response =
        new PaymentResponse(
            requestId,
            authorizeResponse.result(),
            authorizeResponse.reason(),
            authorizeResponse.timestamp(),
            correlationId);
    idempotencyService.store(requestId, request, response);
    log.info(
        "Processed payment requestId={} correlationId={} region={} status={}",
        requestId,
        correlationId,
        region,
        authorizeResponse.result());
    return response;
  }

  public PaymentResponse getPayment(String requestId, String correlationId) {
    AuthorizeResponse authorizeResponse = call(() -> authorizerClient.getAuthorization(requestId));
    return new PaymentResponse(
        requestId,
        authorizeResponse.result(),
        authorizeResponse.reason(),
        authorizeResponse.timestamp(),
        correlationId);
  }

  /**
   * Translates a circuit-breaker rejection into a domain exception. Every other failure mode
   * (timeouts, 5xx, connection errors, 404) is already translated by {@link AuthorizerClient}
   * itself before Resilience4j's Retry/CircuitBreaker ever see it, so nothing else needs unwrapping
   * here.
   */
  private static AuthorizeResponse call(Supplier<AuthorizeResponse> invocation) {
    try {
      return invocation.get();
    } catch (CallNotPermittedException e) {
      throw new AuthorizationUnavailableException("Authorizer circuit breaker is open", e);
    }
  }
}
