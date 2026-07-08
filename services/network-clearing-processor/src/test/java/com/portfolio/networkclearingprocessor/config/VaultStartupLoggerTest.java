package com.portfolio.networkclearingprocessor.config;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

class VaultStartupLoggerTest {

  @Test
  void logsSuccessWithoutThrowingWhenRealInfraCredentialsWereFetched() {
    VaultStartupLogger logger =
        new VaultStartupLogger("a-fetched-db-password", "a-fetched-kafka-password", "a-mock-key");
    assertThatCode(() -> logger.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
  }

  @Test
  void logsSuccessWithoutThrowingWhenMockNetworkApiKeyIsAbsent() {
    // mock-clearing-network.api-key is illustrative-only (D10) - absent shouldn't be treated the
    // same as a missing real credential.
    VaultStartupLogger logger =
        new VaultStartupLogger("a-fetched-db-password", "a-fetched-kafka-password", "");
    assertThatCode(() -> logger.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
  }

  @Test
  void warnsWithoutThrowingWhenARealInfraCredentialIsBlank() {
    VaultStartupLogger logger =
        new VaultStartupLogger("", "a-fetched-kafka-password", "a-mock-key");
    assertThatCode(() -> logger.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
  }
}
