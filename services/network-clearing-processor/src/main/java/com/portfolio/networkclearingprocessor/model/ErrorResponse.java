package com.portfolio.networkclearingprocessor.model;

import java.time.Instant;

/**
 * Client-facing error body. Carries a generic code/message only - never a stack trace, SQL error,
 * or internal class name (those go to server-side structured logs, per CLAUDE.md). {@code
 * correlationId} is nullable: it's only known for a lookup that matched a stored settlement row,
 * not for e.g. a malformed path variable.
 */
public record ErrorResponse(String code, String message, String correlationId, Instant timestamp) {}
