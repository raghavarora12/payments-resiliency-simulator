package com.portfolio.merchantapi.model;

import java.time.Instant;

/**
 * Client-facing error body. Carries a generic code/message only - never a stack trace, SQL error,
 * or internal class name (those go to server-side structured logs, per CLAUDE.md).
 */
public record ErrorResponse(String code, String message, String correlationId, Instant timestamp) {}
