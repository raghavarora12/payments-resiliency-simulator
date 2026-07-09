package com.portfolio.merchantapi.exception;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.merchantapi.model.ErrorResponse;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import jakarta.validation.ConstraintViolationException;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * Every {@code @ExceptionHandler} maps to the documented status/{@link ErrorCode} pair
 * (docs/api/merchant-api.openapi.yaml is the contract of record) - a plain unit test, since none of
 * this needs a Spring context to exercise.
 */
class GlobalExceptionHandlerTest {

  private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

  @Test
  void validationFailureMapsTo400() {
    ResponseEntity<ErrorResponse> response =
        handler.handleValidation(new ConstraintViolationException(Set.of()));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.VALIDATION_FAILED.name());
  }

  @Test
  void idempotencyConflictMapsTo409() {
    ResponseEntity<ErrorResponse> response =
        handler.handleIdempotencyConflict(new IdempotencyConflictException("req-1"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT.name());
  }

  @Test
  void paymentNotFoundMapsTo404() {
    ResponseEntity<ErrorResponse> response =
        handler.handlePaymentNotFound(new PaymentNotFoundException("req-1"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.PAYMENT_NOT_FOUND.name());
  }

  @Test
  void idempotencyStoreUnavailableMapsTo503() {
    ResponseEntity<ErrorResponse> response =
        handler.handleIdempotencyStoreUnavailable(
            new IdempotencyStoreUnavailableException("Redis down", new RuntimeException()));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.IDEMPOTENCY_STORE_UNAVAILABLE.name());
  }

  @Test
  void authorizationTimeoutMapsTo504() {
    ResponseEntity<ErrorResponse> response =
        handler.handleAuthorizationTimeout(
            new AuthorizationTimeoutException("timed out", new RuntimeException()));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.AUTHORIZATION_TIMEOUT.name());
  }

  @Test
  void authorizationUnavailableMapsTo503() {
    ResponseEntity<ErrorResponse> response =
        handler.handleAuthorizationUnavailable(
            new AuthorizationUnavailableException("unreachable", new RuntimeException()));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.AUTHORIZATION_UNAVAILABLE.name());
  }

  @Test
  void genericPaymentProcessingFailureMapsTo502() {
    // Single-arg constructor (no cause) - the branch a plain, non-chained processing failure uses.
    ResponseEntity<ErrorResponse> response =
        handler.handlePaymentProcessing(new PaymentProcessingException("failed"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.INTERNAL_ERROR.name());
  }

  @Test
  void rateLimitedMapsTo429() {
    RequestNotPermitted ex =
        RequestNotPermitted.createRequestNotPermitted(
            RateLimiter.of("payments", RateLimiterConfig.ofDefaults()));

    ResponseEntity<ErrorResponse> response = handler.handleRateLimited(ex);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.RATE_LIMITED.name());
  }

  @Test
  void unmatchedRouteMapsToPlain404WithNoBody() {
    ResponseEntity<Void> response = handler.handleNoRouteMatched();

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(response.getBody()).isNull();
  }

  @Test
  void unexpectedExceptionMapsTo500() {
    ResponseEntity<ErrorResponse> response = handler.handleUnexpected(new RuntimeException("boom"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    assertThat(response.getBody().code()).isEqualTo(ErrorCode.INTERNAL_ERROR.name());
  }
}
