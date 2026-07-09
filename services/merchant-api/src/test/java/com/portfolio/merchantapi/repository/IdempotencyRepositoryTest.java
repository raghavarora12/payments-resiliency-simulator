package com.portfolio.merchantapi.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.portfolio.merchantapi.exception.IdempotencyStoreUnavailableException;
import com.portfolio.merchantapi.exception.PaymentProcessingException;
import com.portfolio.merchantapi.model.AuthorizationStatus;
import com.portfolio.merchantapi.model.PaymentResponse;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exercises the real Redis round-trip (Testcontainers) for the happy path, per PLAN.md Phase 4's
 * "Testcontainers w/ real Redis" testing bullet, plus the fail-closed path (PLAN.md D15) against a
 * mocked template so it's deterministic without needing to actually kill the container.
 */
class IdempotencyRepositoryTest {

  private static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  private static LettuceConnectionFactory connectionFactory;

  @BeforeAll
  static void startRedis() {
    REDIS.start();
    connectionFactory =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
    connectionFactory.afterPropertiesSet();
  }

  @AfterAll
  static void stopRedis() {
    connectionFactory.destroy();
    REDIS.stop();
  }

  private IdempotencyRepository newRepository() {
    StringRedisTemplate redisTemplate = new StringRedisTemplate(connectionFactory);
    redisTemplate.afterPropertiesSet();
    return new IdempotencyRepository(
        redisTemplate, JsonMapper.builder().build(), Duration.ofHours(24));
  }

  @Test
  void findReturnsEmptyForAnUnknownRequestId() {
    IdempotencyRepository repository = newRepository();

    assertThat(repository.find("no-such-request-id")).isEmpty();
  }

  @Test
  void savedRecordRoundTripsThroughRedisIntact() {
    IdempotencyRepository repository = newRepository();
    PaymentResponse response =
        new PaymentResponse(
            "3fa85f64-5717-4562-b3fc-2c963f66afa6",
            AuthorizationStatus.APPROVED,
            null,
            Instant.parse("2026-07-07T12:00:00Z"),
            "corr-1");
    StoredPayment record = new StoredPayment("deadbeef", response);

    repository.save("3fa85f64-5717-4562-b3fc-2c963f66afa6", record);

    assertThat(repository.find("3fa85f64-5717-4562-b3fc-2c963f66afa6")).contains(record);
  }

  @Test
  void findFailsClosedWhenRedisIsUnreachable() {
    StringRedisTemplate brokenTemplate = mock(StringRedisTemplate.class);
    when(brokenTemplate.opsForValue())
        .thenThrow(new QueryTimeoutException("Redis command timed out"));
    IdempotencyRepository repository =
        new IdempotencyRepository(
            brokenTemplate, JsonMapper.builder().build(), Duration.ofHours(24));

    assertThatThrownBy(() -> repository.find("any-request-id"))
        .isInstanceOf(IdempotencyStoreUnavailableException.class);
  }

  @Test
  void findSurfacesACorruptStoredRecordAsAProcessingFailureRatherThanACacheMiss() {
    StringRedisTemplate templateWithCorruptValue = mock(StringRedisTemplate.class);
    ValueOperations<String, String> ops = mock(ValueOperations.class);
    when(templateWithCorruptValue.opsForValue()).thenReturn(ops);
    when(ops.get("merchant-api:idempotency:req-corrupt")).thenReturn("not valid json {{{");
    IdempotencyRepository repository =
        new IdempotencyRepository(
            templateWithCorruptValue, JsonMapper.builder().build(), Duration.ofHours(24));

    assertThatThrownBy(() -> repository.find("req-corrupt"))
        .isInstanceOf(PaymentProcessingException.class);
  }

  @Test
  void saveFailsClosedWhenRedisIsUnreachable() {
    StringRedisTemplate brokenTemplate = mock(StringRedisTemplate.class);
    when(brokenTemplate.opsForValue())
        .thenThrow(new QueryTimeoutException("Redis command timed out"));
    IdempotencyRepository repository =
        new IdempotencyRepository(
            brokenTemplate, JsonMapper.builder().build(), Duration.ofHours(24));
    PaymentResponse response =
        new PaymentResponse(
            "3fa85f64-5717-4562-b3fc-2c963f66afa6",
            AuthorizationStatus.APPROVED,
            null,
            Instant.parse("2026-07-07T12:00:00Z"),
            "corr-1");

    assertThatThrownBy(
            () ->
                repository.save(
                    "3fa85f64-5717-4562-b3fc-2c963f66afa6",
                    new StoredPayment("deadbeef", response)))
        .isInstanceOf(IdempotencyStoreUnavailableException.class);
  }
}
