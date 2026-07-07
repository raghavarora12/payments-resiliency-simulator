package com.portfolio.merchantapi.service;

import com.portfolio.merchantapi.exception.IdempotencyConflictException;
import com.portfolio.merchantapi.model.PaymentRequest;
import com.portfolio.merchantapi.model.PaymentResponse;
import com.portfolio.merchantapi.repository.IdempotencyRepository;
import com.portfolio.merchantapi.repository.StoredPayment;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Implements PLAN.md D8's replay semantics on top of {@link IdempotencyRepository}: same Request-Id
 * + same payload returns the original result, same Request-Id + a different payload is a conflict.
 * Payload equality is checked via a SHA-256 fingerprint rather than storing the raw request, so the
 * card token isn't kept in Redis any longer than computing the fingerprint needs it.
 */
@Service
public class IdempotencyService {

  private final IdempotencyRepository repository;

  public IdempotencyService(IdempotencyRepository repository) {
    this.repository = repository;
  }

  /**
   * Returns the cached response for a replayed request, or empty if this is the first time {@code
   * requestId} has been seen. Throws {@link IdempotencyConflictException} if {@code requestId} was
   * already used with a different {@code request} payload.
   */
  public Optional<PaymentResponse> checkForReplay(String requestId, PaymentRequest request) {
    Optional<StoredPayment> stored = repository.find(requestId);
    if (stored.isEmpty()) {
      return Optional.empty();
    }
    StoredPayment existing = stored.get();
    if (!existing.requestFingerprint().equals(fingerprint(request))) {
      throw new IdempotencyConflictException(requestId);
    }
    return Optional.of(existing.response());
  }

  public void store(String requestId, PaymentRequest request, PaymentResponse response) {
    repository.save(requestId, new StoredPayment(fingerprint(request), response));
  }

  private static String fingerprint(PaymentRequest request) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash =
          digest.digest(
              (request.amount().toPlainString() + '|' + request.cardToken())
                  .getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
      // SHA-256 is a mandatory JDK algorithm (JLS security provider baseline) - unreachable.
      throw new IllegalStateException("SHA-256 MessageDigest unavailable", e);
    }
  }
}
