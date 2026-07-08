package com.portfolio.networkclearingprocessor.model;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Deserialized form of a {@code PaymentAuthorized} Kafka message value - field names/types mirror
 * docs/events/payment-authorized.schema.json exactly (also payment-network-authorizer's {@code
 * OutboxEventPayload}, the producing side of this same contract). Not a controller-boundary DTO, so
 * no Jakarta Bean Validation here per CLAUDE.md's validation standard - the schema is entirely
 * internal, produced only by our own OutboxPublisher.
 */
public record PaymentAuthorizedEvent(
    int schemaVersion,
    String eventType,
    String eventId,
    String requestId,
    String correlationId,
    String region,
    BigDecimal amount,
    Instant authorizedAt) {}
