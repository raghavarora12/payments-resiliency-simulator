package com.portfolio.paymentnetworkauthorizer.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Confirms at startup that Vault actually supplied this service's secrets (PLAN.md Phase 12) - logs
 * presence only, never the values themselves. Distinguishes the real infra credentials (Postgres,
 * Kafka) from the synthetic/illustrative {@code mock-auth-network.api-key} (D10) in the log line,
 * so the split documented in ADR-0008 is visible at a glance, not just in docs. Only active when
 * Vault is enabled ({@code spring.cloud.vault.enabled=true}, the Docker Compose path) - local
 * {@code bootRun} without Vault has nothing to confirm.
 */
@Component
@ConditionalOnProperty(name = "spring.cloud.vault.enabled", havingValue = "true")
public class VaultStartupLogger implements ApplicationRunner {

  private static final Logger log = LoggerFactory.getLogger(VaultStartupLogger.class);

  private final String dbPassword;
  private final String kafkaSaslPassword;
  private final String mockAuthNetworkApiKey;

  public VaultStartupLogger(
      @Value("${db.password:}") String dbPassword,
      @Value("${kafka.sasl.password:}") String kafkaSaslPassword,
      @Value("${mock-auth-network.api-key:}") String mockAuthNetworkApiKey) {
    this.dbPassword = dbPassword;
    this.kafkaSaslPassword = kafkaSaslPassword;
    this.mockAuthNetworkApiKey = mockAuthNetworkApiKey;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (dbPassword.isBlank() || kafkaSaslPassword.isBlank()) {
      log.warn(
          "Vault is enabled but secret/payment-network-authorizer's real infra credentials"
              + " (db.password/kafka.sasl.password) were not fully fetched - check"
              + " scripts/seed-vault.sh ran before this service started");
      return;
    }
    log.info(
        "Vault secrets loaded successfully from secret/payment-network-authorizer: real infra"
            + " credentials (db, kafka) present, illustrative mock-auth-network.api-key {} present"
            + " (values not logged)",
        mockAuthNetworkApiKey.isBlank() ? "not" : "also");
  }
}
