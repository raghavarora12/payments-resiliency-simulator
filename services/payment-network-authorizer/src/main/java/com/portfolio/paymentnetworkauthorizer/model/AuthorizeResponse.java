package com.portfolio.paymentnetworkauthorizer.model;

import java.time.Instant;

/** Response body for both {@code POST /internal/authorize} and the {@code GET} lookup. */
public record AuthorizeResponse(AuthorizationStatus result, String reason, Instant timestamp) {}
