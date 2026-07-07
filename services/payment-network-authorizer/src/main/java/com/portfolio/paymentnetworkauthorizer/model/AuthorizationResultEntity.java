package com.portfolio.paymentnetworkauthorizer.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** JPA entity for the {@code authorization_result} table - one row per {@code Request-Id}. */
@Entity
@Table(name = "authorization_result")
public class AuthorizationResultEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "request_id", nullable = false, unique = true)
  private String requestId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private AuthorizationStatus result;

  private String reason;

  @Column(nullable = false, length = 16)
  private String region;

  @Column(name = "authorized_at", nullable = false)
  private Instant authorizedAt;

  protected AuthorizationResultEntity() {
    // JPA
  }

  public AuthorizationResultEntity(
      String requestId,
      AuthorizationStatus result,
      String reason,
      String region,
      Instant authorizedAt) {
    this.requestId = requestId;
    this.result = result;
    this.reason = reason;
    this.region = region;
    this.authorizedAt = authorizedAt;
  }

  public String requestId() {
    return requestId;
  }

  public AuthorizationStatus result() {
    return result;
  }

  public String reason() {
    return reason;
  }

  public String region() {
    return region;
  }

  public Instant authorizedAt() {
    return authorizedAt;
  }
}
