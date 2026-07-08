package com.portfolio.networkclearingprocessor.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * JPA entity for the {@code settlement} table - one row per {@code requestId}, written once by
 * {@code ClearingService} after a {@code PaymentAuthorized} event is either successfully cleared or
 * its retries against the mock clearing network are exhausted (PLAN.md D11's status-column
 * dead-letter).
 */
@Entity
@Table(name = "settlement")
public class SettlementEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "request_id", nullable = false, unique = true)
  private String requestId;

  @Column(name = "correlation_id", nullable = false)
  private String correlationId;

  @Column(nullable = false, length = 16)
  private String region;

  @Column(nullable = false, precision = 19, scale = 2)
  private BigDecimal amount;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private SettlementStatus status;

  private String reason;

  @Column(name = "authorized_at", nullable = false)
  private Instant authorizedAt;

  @Column(name = "settled_at", nullable = false)
  private Instant settledAt;

  protected SettlementEntity() {
    // JPA
  }

  public SettlementEntity(
      String requestId,
      String correlationId,
      String region,
      BigDecimal amount,
      SettlementStatus status,
      String reason,
      Instant authorizedAt,
      Instant settledAt) {
    this.requestId = requestId;
    this.correlationId = correlationId;
    this.region = region;
    this.amount = amount;
    this.status = status;
    this.reason = reason;
    this.authorizedAt = authorizedAt;
    this.settledAt = settledAt;
  }

  public Long id() {
    return id;
  }

  public String requestId() {
    return requestId;
  }

  public String correlationId() {
    return correlationId;
  }

  public String region() {
    return region;
  }

  public BigDecimal amount() {
    return amount;
  }

  public SettlementStatus status() {
    return status;
  }

  public String reason() {
    return reason;
  }

  public Instant authorizedAt() {
    return authorizedAt;
  }

  public Instant settledAt() {
    return settledAt;
  }
}
