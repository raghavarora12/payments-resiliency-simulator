package com.portfolio.merchantapi.repository;

import com.portfolio.merchantapi.exception.IdempotencyStoreUnavailableException;
import com.portfolio.merchantapi.exception.PaymentProcessingException;
import java.time.Duration;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Redis adapter for the idempotency store. On any Redis connection failure or timeout, throws
 * {@link IdempotencyStoreUnavailableException} rather than swallowing the error - merchant-api
 * fails closed on this (PLAN.md D15), so a caller-visible 503 is the correct outcome, not a quiet
 * fallback to "not found".
 */
@Repository
public class IdempotencyRepository {

  private static final String KEY_PREFIX = "merchant-api:idempotency:";

  private final StringRedisTemplate redisTemplate;
  private final ObjectMapper objectMapper;
  private final Duration ttl;

  public IdempotencyRepository(
      StringRedisTemplate redisTemplate,
      ObjectMapper objectMapper,
      @Value("${merchant-api.idempotency.ttl}") Duration ttl) {
    this.redisTemplate = redisTemplate;
    this.objectMapper = objectMapper;
    this.ttl = ttl;
  }

  public Optional<StoredPayment> find(String requestId) {
    String json;
    try {
      json = redisTemplate.opsForValue().get(key(requestId));
    } catch (DataAccessException e) {
      throw new IdempotencyStoreUnavailableException("Redis lookup failed", e);
    }
    if (json == null) {
      return Optional.empty();
    }
    try {
      return Optional.of(objectMapper.readValue(json, StoredPayment.class));
    } catch (JacksonException e) {
      // The value at this key was written by this same service via save() below, so a malformed
      // value here means data corruption, not caller error - surface it as a processing failure
      // rather than silently treating it as a cache miss (which would skip the conflict check).
      throw new PaymentProcessingException("Corrupt idempotency record for " + requestId, e);
    }
  }

  public void save(String requestId, StoredPayment record) {
    String json;
    try {
      json = objectMapper.writeValueAsString(record);
    } catch (JacksonException e) {
      throw new PaymentProcessingException("Failed to serialize idempotency record", e);
    }
    try {
      redisTemplate.opsForValue().set(key(requestId), json, ttl);
    } catch (DataAccessException e) {
      throw new IdempotencyStoreUnavailableException("Redis write failed", e);
    }
  }

  private static String key(String requestId) {
    return KEY_PREFIX + requestId;
  }
}
