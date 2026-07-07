/**
 * Wiring for cross-cutting adapters: Kafka consumer (SASL_PLAIN, manual ack), the Resilience4j
 * retry-with-backoff config around the mock clearing network, and Vault-sourced credentials.
 */
package com.portfolio.networkclearingprocessor.config;
