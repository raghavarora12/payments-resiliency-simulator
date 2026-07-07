package com.portfolio.merchantapi.model;

import java.time.Instant;

/**
 * Response body for both {@code POST /payments} and {@code GET /payments/{id}}. {@code paymentId}
 * is the value of the {@code Request-Id} header - payment-network-authorizer keys its stored result
 * on it (see PLAN.md D12), so it doubles as the lookup id for the GET endpoint.
 */
public record PaymentResponse(
    String paymentId,
    AuthorizationStatus status,
    String reason,
    Instant timestamp,
    String correlationId) {}
