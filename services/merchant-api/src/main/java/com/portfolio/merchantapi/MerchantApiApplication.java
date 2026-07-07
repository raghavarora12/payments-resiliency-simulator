package com.portfolio.merchantapi;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for merchant-api - the merchant-facing edge service. Accepts {@code POST /payments},
 * checks idempotency against Redis, then delegates to payment-network-authorizer synchronously.
 */
@SpringBootApplication
public class MerchantApiApplication {

  public static void main(String[] args) {
    SpringApplication.run(MerchantApiApplication.class, args);
  }
}
