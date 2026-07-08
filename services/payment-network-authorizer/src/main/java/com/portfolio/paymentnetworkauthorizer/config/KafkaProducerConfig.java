package com.portfolio.paymentnetworkauthorizer.config;

import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;

/**
 * A {@code KafkaTemplate<String, String>} built explicitly from {@code spring.kafka.*} ({@link
 * KafkaProperties}), rather than relying on Boot's auto-configured template - that one is typed
 * {@code KafkaTemplate<?, ?>}, and {@link OutboxPublisher} needs a concrete {@code <String,
 * String>} to inject without ambiguity.
 */
@Configuration
public class KafkaProducerConfig {

  @Bean
  public ProducerFactory<String, String> outboxProducerFactory(KafkaProperties kafkaProperties) {
    return new DefaultKafkaProducerFactory<>(kafkaProperties.buildProducerProperties());
  }

  @Bean
  public KafkaTemplate<String, String> kafkaTemplate(
      ProducerFactory<String, String> outboxProducerFactory) {
    return new KafkaTemplate<>(outboxProducerFactory);
  }
}
