package com.portfolio.paymentnetworkauthorizer.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * JPA entity for the {@code outbox} table. Written in the same transaction as {@link
 * AuthorizationResultEntity} for an APPROVED result (SPEC.md's transactional outbox pattern);
 * {@code published} starts false and Phase 5c's {@code OutboxPublisher} flips it once the row's
 * {@code payload} (a {@code PaymentAuthorized} JSON document, see
 * docs/events/payment-authorized.schema.json) has been published to Kafka.
 */
@Entity
@Table(name = "outbox")
public class OutboxEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "event_type", nullable = false, length = 64)
  private String eventType;

  // Deliberately not @Lob: on Postgres that maps a String to a large object (OID), which the
  // driver refuses to read outside an explicit non-autocommit transaction ("Large Objects may
  // not be used in auto-commit mode") - a real bug PLAN.md Phase 5e's Testcontainers test caught.
  // The migration already defines this column as plain TEXT, which a bare String maps to directly.
  @Column(nullable = false, columnDefinition = "TEXT")
  private String payload;

  @Column(nullable = false, length = 16)
  private String region;

  @Column(name = "correlation_id", nullable = false)
  private String correlationId;

  @Column(nullable = false)
  private boolean published;

  protected OutboxEntity() {
    // JPA
  }

  public OutboxEntity(String eventType, String payload, String region, String correlationId) {
    this.eventType = eventType;
    this.payload = payload;
    this.region = region;
    this.correlationId = correlationId;
    this.published = false;
  }

  public Long id() {
    return id;
  }

  public String eventType() {
    return eventType;
  }

  public String payload() {
    return payload;
  }

  public String region() {
    return region;
  }

  public String correlationId() {
    return correlationId;
  }

  public boolean published() {
    return published;
  }
}
