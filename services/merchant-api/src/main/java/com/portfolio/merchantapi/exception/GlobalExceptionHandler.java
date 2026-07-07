package com.portfolio.merchantapi.exception;

import com.portfolio.merchantapi.config.CorrelationIdFilter;
import com.portfolio.merchantapi.model.ErrorResponse;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Centralized exception-to-response mapping. Every handler here returns a generic {@link
 * ErrorResponse} (code + message + correlation id) - full exception detail (stack traces,
 * downstream error bodies) is logged server-side only, never serialized to the client, per
 * CLAUDE.md's error-handling standard.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler({
    MethodArgumentNotValidException.class,
    ConstraintViolationException.class,
    MissingRequestHeaderException.class
  })
  public ResponseEntity<ErrorResponse> handleValidation(Exception ex) {
    log.warn("Request validation failed: {}", ex.getMessage());
    return build(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Request validation failed");
  }

  @ExceptionHandler(IdempotencyConflictException.class)
  public ResponseEntity<ErrorResponse> handleIdempotencyConflict(IdempotencyConflictException ex) {
    log.warn("Idempotency conflict: {}", ex.getMessage());
    return build(
        HttpStatus.CONFLICT,
        ErrorCode.IDEMPOTENCY_CONFLICT,
        "Request-Id was already used with a different request payload");
  }

  @ExceptionHandler(PaymentNotFoundException.class)
  public ResponseEntity<ErrorResponse> handlePaymentNotFound(PaymentNotFoundException ex) {
    log.info("Payment not found: {}", ex.getMessage());
    return build(HttpStatus.NOT_FOUND, ErrorCode.PAYMENT_NOT_FOUND, "No payment found for that id");
  }

  @ExceptionHandler(IdempotencyStoreUnavailableException.class)
  public ResponseEntity<ErrorResponse> handleIdempotencyStoreUnavailable(
      IdempotencyStoreUnavailableException ex) {
    log.error("Idempotency store (Redis) unavailable - failing closed", ex);
    return build(
        HttpStatus.SERVICE_UNAVAILABLE,
        ErrorCode.IDEMPOTENCY_STORE_UNAVAILABLE,
        "Payment could not be safely processed right now - please retry");
  }

  @ExceptionHandler(AuthorizationTimeoutException.class)
  public ResponseEntity<ErrorResponse> handleAuthorizationTimeout(
      AuthorizationTimeoutException ex) {
    log.error("Authorization call timed out", ex);
    return build(
        HttpStatus.GATEWAY_TIMEOUT,
        ErrorCode.AUTHORIZATION_TIMEOUT,
        "Authorization did not complete in time - please retry");
  }

  @ExceptionHandler(AuthorizationUnavailableException.class)
  public ResponseEntity<ErrorResponse> handleAuthorizationUnavailable(
      AuthorizationUnavailableException ex) {
    log.error("Authorization service unavailable", ex);
    return build(
        HttpStatus.SERVICE_UNAVAILABLE,
        ErrorCode.AUTHORIZATION_UNAVAILABLE,
        "Authorization is temporarily unavailable - please retry");
  }

  @ExceptionHandler(PaymentProcessingException.class)
  public ResponseEntity<ErrorResponse> handlePaymentProcessing(PaymentProcessingException ex) {
    log.error("Payment processing failed", ex);
    return build(HttpStatus.BAD_GATEWAY, ErrorCode.INTERNAL_ERROR, "Payment processing failed");
  }

  @ExceptionHandler(RequestNotPermitted.class)
  public ResponseEntity<ErrorResponse> handleRateLimited(RequestNotPermitted ex) {
    log.warn("Request rejected by rate limiter: {}", ex.getMessage());
    return build(
        HttpStatus.TOO_MANY_REQUESTS,
        ErrorCode.RATE_LIMITED,
        "Too many requests - please slow down");
  }

  @ExceptionHandler(NoResourceFoundException.class)
  public ResponseEntity<Void> handleNoRouteMatched() {
    // A request to a path outside this contract entirely - a plain 404 is correct here, not a
    // wrapped ErrorResponse for an "unexpected" 500.
    return ResponseEntity.notFound().build();
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
    log.error("Unexpected error", ex);
    return build(
        HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR, "An unexpected error occurred");
  }

  private ResponseEntity<ErrorResponse> build(HttpStatus status, ErrorCode code, String message) {
    String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
    return ResponseEntity.status(status)
        .body(new ErrorResponse(code.name(), message, correlationId, Instant.now()));
  }
}
