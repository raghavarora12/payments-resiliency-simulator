package com.portfolio.networkclearingprocessor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for network-clearing-processor - mimics the payment network's settlement/clearing
 * process. Consumes {@code PaymentAuthorized} from its region's Kafka topic and writes a final
 * cleared record to the settlement store.
 */
@SpringBootApplication
public class NetworkClearingProcessorApplication {

  public static void main(String[] args) {
    SpringApplication.run(NetworkClearingProcessorApplication.class, args);
  }
}
