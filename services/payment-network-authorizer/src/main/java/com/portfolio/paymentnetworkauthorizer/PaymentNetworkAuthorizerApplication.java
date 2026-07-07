package com.portfolio.paymentnetworkauthorizer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for payment-network-authorizer - mimics a payment network's authorization processor.
 * Persists the authorization result and an outbox row in one transaction, then a polling publisher
 * drains the outbox to Kafka.
 */
@SpringBootApplication
public class PaymentNetworkAuthorizerApplication {

  public static void main(String[] args) {
    SpringApplication.run(PaymentNetworkAuthorizerApplication.class, args);
  }
}
