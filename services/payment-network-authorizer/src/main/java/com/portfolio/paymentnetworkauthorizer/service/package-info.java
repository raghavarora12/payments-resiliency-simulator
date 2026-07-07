/**
 * Authorization domain logic: the idempotent check-before-process flow, the circuit-breaker-wrapped
 * mock authorization network client, and the outbox-draining publisher that relays {@code
 * PaymentAuthorized} to Kafka.
 */
package com.portfolio.paymentnetworkauthorizer.service;
