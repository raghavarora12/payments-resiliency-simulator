package com.portfolio.merchantapi.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.portfolio.merchantapi.exception.IdempotencyConflictException;
import com.portfolio.merchantapi.model.AuthorizationStatus;
import com.portfolio.merchantapi.model.PaymentRequest;
import com.portfolio.merchantapi.model.PaymentResponse;
import com.portfolio.merchantapi.repository.IdempotencyRepository;
import com.portfolio.merchantapi.repository.StoredPayment;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

  private static final String REQUEST_ID = "3fa85f64-5717-4562-b3fc-2c963f66afa6";

  @Mock private IdempotencyRepository repository;

  private IdempotencyService service;

  @BeforeEach
  void setUp() {
    service = new IdempotencyService(repository);
  }

  @Test
  void firstTimeSeeingARequestIdReturnsEmpty() {
    when(repository.find(REQUEST_ID)).thenReturn(Optional.empty());

    Optional<PaymentResponse> result =
        service.checkForReplay(REQUEST_ID, request(new BigDecimal("10.00")));

    assertThat(result).isEmpty();
  }

  @Test
  void replayingTheSameRequestIdAndPayloadReturnsTheCachedResponse() {
    PaymentRequest request = request(new BigDecimal("10.00"));
    PaymentResponse cachedResponse =
        new PaymentResponse(
            REQUEST_ID, AuthorizationStatus.APPROVED, null, Instant.now(), "corr-1");
    StoredPayment stored = new StoredPayment(fingerprintOf(request), cachedResponse);
    when(repository.find(REQUEST_ID)).thenReturn(Optional.of(stored));

    Optional<PaymentResponse> result = service.checkForReplay(REQUEST_ID, request);

    assertThat(result).contains(cachedResponse);
  }

  @Test
  void replayingTheSameRequestIdWithADifferentPayloadThrowsConflict() {
    PaymentRequest original = request(new BigDecimal("10.00"));
    PaymentRequest different = request(new BigDecimal("20.00"));
    StoredPayment stored =
        new StoredPayment(
            fingerprintOf(original),
            new PaymentResponse(
                REQUEST_ID, AuthorizationStatus.APPROVED, null, Instant.now(), "corr-1"));
    when(repository.find(REQUEST_ID)).thenReturn(Optional.of(stored));

    assertThatThrownBy(() -> service.checkForReplay(REQUEST_ID, different))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void storeSavesUnderTheFingerprintOfTheGivenRequest() {
    PaymentRequest request = request(new BigDecimal("10.00"));
    PaymentResponse response =
        new PaymentResponse(
            REQUEST_ID, AuthorizationStatus.APPROVED, null, Instant.now(), "corr-1");

    service.store(REQUEST_ID, request, response);

    verify(repository).save(eq(REQUEST_ID), any(StoredPayment.class));
  }

  private static PaymentRequest request(BigDecimal amount) {
    return new PaymentRequest(amount, "tok_synthetic_4242424242424242");
  }

  /** Mirrors IdempotencyService's private fingerprint algorithm for test fixture construction. */
  private static String fingerprintOf(PaymentRequest request) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash =
          digest.digest(
              (request.amount().toPlainString() + '|' + request.cardToken())
                  .getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
