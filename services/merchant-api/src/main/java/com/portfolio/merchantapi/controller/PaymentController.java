package com.portfolio.merchantapi.controller;

import com.portfolio.merchantapi.config.CorrelationIdFilter;
import com.portfolio.merchantapi.model.PaymentRequest;
import com.portfolio.merchantapi.model.PaymentResponse;
import com.portfolio.merchantapi.service.PaymentService;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public payments API - see docs/api/merchant-api.openapi.yaml, the contract of record. Both
 * endpoints share a {@code @RateLimiter}: this is the only publicly-reachable surface (via the
 * router), so it's the one place abuse protection matters for this demo.
 */
@RestController
@RequestMapping("/payments")
@Validated
@RateLimiter(name = "payments")
public class PaymentController {

  private static final String UUID_PATTERN =
      "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";

  private final PaymentService paymentService;

  public PaymentController(PaymentService paymentService) {
    this.paymentService = paymentService;
  }

  @PostMapping
  public ResponseEntity<PaymentResponse> createPayment(
      @RequestHeader("Request-Id") @Pattern(regexp = UUID_PATTERN) String requestId,
      @Valid @RequestBody PaymentRequest request) {
    PaymentResponse response = paymentService.createPayment(request, requestId, correlationId());
    return ResponseEntity.ok(response);
  }

  @GetMapping("/{id}")
  public ResponseEntity<PaymentResponse> getPayment(
      @PathVariable @Pattern(regexp = UUID_PATTERN) String id) {
    PaymentResponse response = paymentService.getPayment(id, correlationId());
    return ResponseEntity.ok(response);
  }

  private static String correlationId() {
    return MDC.get(CorrelationIdFilter.MDC_KEY);
  }
}
