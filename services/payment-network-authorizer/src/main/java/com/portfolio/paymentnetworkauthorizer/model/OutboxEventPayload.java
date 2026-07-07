package com.portfolio.paymentnetworkauthorizer.model;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The {@code PaymentAuthorized} event body serialized into {@link OutboxEntity#payload()} - field
 * names and required-ness match docs/events/payment-authorized.schema.json exactly.
 */
public record OutboxEventPayload(
    int schemaVersion,
    String eventType,
    String eventId,
    String requestId,
    String correlationId,
    String region,
    BigDecimal amount,
    Instant authorizedAt) {}
