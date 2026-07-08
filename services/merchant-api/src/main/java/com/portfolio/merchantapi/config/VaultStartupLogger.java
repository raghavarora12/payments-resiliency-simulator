package com.portfolio.merchantapi.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Confirms at startup that Vault actually supplied this service's secrets (PLAN.md Phase 12) - logs
 * presence only, never the value itself, same masking discipline as {@code cardToken} elsewhere in
 * this service. Only active when Vault is enabled ({@code spring.cloud.vault.enabled=true}, the
 * Docker Compose path) - local {@code bootRun} without Vault has nothing to confirm.
 */
@Component
@ConditionalOnProperty(name = "spring.cloud.vault.enabled", havingValue = "true")
public class VaultStartupLogger implements ApplicationRunner {

  private static final Logger log = LoggerFactory.getLogger(VaultStartupLogger.class);

  private final String redisPassword;

  public VaultStartupLogger(@Value("${redis.password:}") String redisPassword) {
    this.redisPassword = redisPassword;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (redisPassword.isBlank()) {
      log.warn(
          "Vault is enabled but secret/merchant-api's redis.password was not fetched - check"
              + " scripts/seed-vault.sh ran before this service started");
      return;
    }
    log.info("Vault secrets loaded successfully from secret/merchant-api (values not logged)");
  }
}
