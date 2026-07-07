package com.portfolio.merchantapi.service;

import com.portfolio.merchantapi.exception.AuthorizationTimeoutException;
import com.portfolio.merchantapi.exception.AuthorizationUnavailableException;
import com.portfolio.merchantapi.exception.PaymentNotFoundException;
import com.portfolio.merchantapi.exception.PaymentProcessingException;
import com.portfolio.merchantapi.model.AuthorizeRequest;
import com.portfolio.merchantapi.model.AuthorizeResponse;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import java.net.ConnectException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * REST client for payment-network-authorizer's internal contract (see
 * docs/api/payment-network-authorizer.openapi.yaml), guarded by its own Resilience4j {@code
 * CircuitBreaker}/{@code Retry} instance named {@code authorizer} - distinct from the authorizer's
 * own internal breaker around the mock auth network (SPEC.md).
 *
 * <p>Deliberately does <b>not</b> use {@code @TimeLimiter}, despite PLAN.md's original
 * TimeLimiter+Retry+CircuitBreaker wording: Resilience4j's {@code @TimeLimiter} only applies to
 * methods returning {@code CompletableFuture}/{@code CompletionStage}, and its Spring-annotation
 * composition with {@code @Retry} does not reliably re-invoke the method on failure - a
 * long-standing, still-open upstream gap (resilience4j/resilience4j#823, #971, #984). Bounding a
 * hung call is instead achieved by the {@link RestClient}'s own connect/read timeout
 * (AuthorizerClientConfig), which produces the exact same client-visible outcome
 * (AuthorizationTimeoutException, see {@link #translateConnectivityException}) without depending on
 * that broken composition. {@code @CircuitBreaker} and {@code @Retry} alone are Resilience4j's
 * best-tested combination for a plain blocking call, which is what this now is.
 *
 * <p>Callers (see {@code PaymentService}) invoke these through this bean's Spring-proxied methods -
 * never self-invoked from within this class - so the AOP-woven annotations actually apply.
 */
@Service
public class AuthorizerClient {

  private final RestClient restClient;

  public AuthorizerClient(RestClient authorizerRestClient) {
    this.restClient = authorizerRestClient;
  }

  @CircuitBreaker(name = "authorizer")
  @Retry(name = "authorizer")
  public AuthorizeResponse authorize(AuthorizeRequest request) {
    try {
      return restClient
          .post()
          .uri("/internal/authorize")
          .body(request)
          .retrieve()
          .body(AuthorizeResponse.class);
    } catch (HttpStatusCodeException e) {
      throw translateStatusException(e, "POST /internal/authorize");
    } catch (ResourceAccessException e) {
      throw translateConnectivityException(e);
    }
  }

  @CircuitBreaker(name = "authorizer")
  @Retry(name = "authorizer")
  public AuthorizeResponse getAuthorization(String requestId) {
    try {
      return restClient
          .get()
          .uri("/internal/authorize/{requestId}", requestId)
          .retrieve()
          .body(AuthorizeResponse.class);
    } catch (HttpClientErrorException.NotFound e) {
      throw new PaymentNotFoundException(requestId);
    } catch (HttpStatusCodeException e) {
      throw translateStatusException(e, "GET /internal/authorize/{requestId}");
    } catch (ResourceAccessException e) {
      throw translateConnectivityException(e);
    }
  }

  private static PaymentProcessingException translateStatusException(
      HttpStatusCodeException e, String operation) {
    if (e.getStatusCode().equals(HttpStatus.SERVICE_UNAVAILABLE)) {
      return new AuthorizationUnavailableException(
          "payment-network-authorizer reported itself unavailable for " + operation, e);
    }
    return new PaymentProcessingException(
        "payment-network-authorizer returned " + e.getStatusCode() + " for " + operation, e);
  }

  private static PaymentProcessingException translateConnectivityException(
      ResourceAccessException e) {
    if (e.getCause() instanceof ConnectException) {
      return new AuthorizationUnavailableException(
          "Could not connect to payment-network-authorizer", e);
    }
    return new AuthorizationTimeoutException("Call to payment-network-authorizer timed out", e);
  }
}
