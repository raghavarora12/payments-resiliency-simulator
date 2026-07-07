package com.portfolio.networkclearingprocessor.exception;

import com.portfolio.networkclearingprocessor.model.ErrorResponse;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Centralized exception-to-response mapping. Every handler here returns a generic {@link
 * ErrorResponse} (code + message) - full exception detail is logged server-side only, never
 * serialized to the client, per CLAUDE.md's error-handling standard.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class})
  public ResponseEntity<ErrorResponse> handleValidation(Exception ex) {
    log.warn("Request validation failed: {}", ex.getMessage());
    return build(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Request validation failed");
  }

  @ExceptionHandler(SettlementNotFoundException.class)
  public ResponseEntity<ErrorResponse> handleSettlementNotFound(SettlementNotFoundException ex) {
    log.info("Settlement not found: {}", ex.getMessage());
    return build(
        HttpStatus.NOT_FOUND, ErrorCode.SETTLEMENT_NOT_FOUND, "No settlement found for that id");
  }

  @ExceptionHandler(SettlementStoreUnavailableException.class)
  public ResponseEntity<ErrorResponse> handleSettlementStoreUnavailable(
      SettlementStoreUnavailableException ex) {
    log.error("Settlement store unavailable", ex);
    return build(
        HttpStatus.SERVICE_UNAVAILABLE,
        ErrorCode.SETTLEMENT_STORE_UNAVAILABLE,
        "Settlements could not be read right now - please retry");
  }

  @ExceptionHandler(NoResourceFoundException.class)
  public ResponseEntity<Void> handleNoRouteMatched() {
    // A request to a path outside this contract entirely (e.g. the wrong port/path) - a plain
    // 404 is correct here, not a wrapped ErrorResponse for an "unexpected" 500.
    return ResponseEntity.notFound().build();
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
    log.error("Unexpected error", ex);
    return build(
        HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR, "An unexpected error occurred");
  }

  private ResponseEntity<ErrorResponse> build(HttpStatus status, ErrorCode code, String message) {
    return ResponseEntity.status(status)
        .body(new ErrorResponse(code.name(), message, null, Instant.now()));
  }
}
