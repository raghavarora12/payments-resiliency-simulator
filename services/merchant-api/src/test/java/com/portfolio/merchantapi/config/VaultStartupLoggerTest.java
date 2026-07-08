package com.portfolio.merchantapi.config;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

class VaultStartupLoggerTest {

  @Test
  void logsSuccessWithoutThrowingWhenRedisPasswordWasFetched() {
    VaultStartupLogger logger = new VaultStartupLogger("a-fetched-password");
    assertThatCode(() -> logger.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
  }

  @Test
  void warnsWithoutThrowingWhenRedisPasswordIsBlank() {
    VaultStartupLogger logger = new VaultStartupLogger("");
    assertThatCode(() -> logger.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
  }
}
