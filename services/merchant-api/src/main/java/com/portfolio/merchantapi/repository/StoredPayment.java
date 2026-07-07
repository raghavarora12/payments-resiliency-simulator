package com.portfolio.merchantapi.repository;

import com.portfolio.merchantapi.model.PaymentResponse;

/**
 * Redis-stored record for a completed payment, keyed by {@code Request-Id}. {@code
 * requestFingerprint} lets {@code IdempotencyService} detect a replay with a different payload
 * (PLAN.md D8) without keeping the original {@code cardToken} around any longer than the
 * fingerprint computation needs it - the stored record itself never holds the card token.
 */
public record StoredPayment(String requestFingerprint, PaymentResponse response) {}
