package com.portfolio.merchantapi.model;

import java.time.Instant;

/**
 * Response body from payment-network-authorizer's internal authorize endpoint, and from its (Phase
 * 4) stored-result lookup used to serve {@code GET /payments/{id}} per PLAN.md D12.
 */
public record AuthorizeResponse(AuthorizationStatus result, String reason, Instant timestamp) {}
