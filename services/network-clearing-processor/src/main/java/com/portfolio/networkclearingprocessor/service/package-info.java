/**
 * Clearing domain logic: the Kafka listener consuming {@code PaymentAuthorized}, the
 * retry-with-backoff-wrapped mock clearing network client, and the manual-offset-commit flow that
 * only acks after a successful settlement write.
 */
package com.portfolio.networkclearingprocessor.service;
