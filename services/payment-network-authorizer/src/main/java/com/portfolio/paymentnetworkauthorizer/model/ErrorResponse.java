package com.portfolio.paymentnetworkauthorizer.model;

import java.time.Instant;

/**
 * Client-facing error body. Carries a generic code/message only - never a stack trace, SQL error,
 * or internal class name (those go to server-side structured logs, per CLAUDE.md). {@code
 * correlationId} is nullable: it's a body field on {@code POST /internal/authorize}, not a header,
 * so it isn't available for every error case (e.g. malformed JSON, or the {@code GET} lookup which
 * has no correlation id at all).
 */
public record ErrorResponse(String code, String message, String correlationId, Instant timestamp) {}
