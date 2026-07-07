package com.portfolio.networkclearingprocessor.config;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * A {@code ConcurrentKafkaListenerContainerFactory<String, String>} built explicitly from {@code
 * spring.kafka.*} ({@link KafkaProperties}), same reasoning as payment-network-authorizer's {@code
 * KafkaProducerConfig}: Boot's auto-configured factory is typed {@code <Object, Object>}, and
 * {@code PaymentAuthorizedListener} needs a concrete {@code <String, String>} to inject without
 * ambiguity.
 *
 * <p>Two settings here are what make SPEC.md's database-outage story work: {@link
 * ContainerProperties.AckMode#MANUAL} means the offset only advances when {@code
 * PaymentAuthorizedListener} explicitly acknowledges a record (i.e. after a successful settlement
 * write), and the {@link DefaultErrorHandler}'s unlimited {@link FixedBackOff} means a record that
 * throws (a sustained {@code clearing_db} outage) is retried in place forever rather than skipped
 * after N attempts - the consumer pauses on that record instead of losing it, and Kafka effectively
 * redelivers once Postgres recovers.
 */
@Configuration
public class KafkaConsumerConfig {

  @Bean
  public ConsumerFactory<String, String> paymentAuthorizedConsumerFactory(
      KafkaProperties kafkaProperties) {
    var props = kafkaProperties.buildConsumerProperties();
    // Manual ack mode (below) requires auto-commit to be off - otherwise the container would
    // commit offsets on its own schedule regardless of whether the record was ever acknowledged.
    props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
    return new DefaultKafkaConsumerFactory<>(props);
  }

  @Bean
  public ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
      ConsumerFactory<String, String> paymentAuthorizedConsumerFactory) {
    ConcurrentKafkaListenerContainerFactory<String, String> factory =
        new ConcurrentKafkaListenerContainerFactory<>();
    factory.setConsumerFactory(paymentAuthorizedConsumerFactory);
    factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL);
    factory.setCommonErrorHandler(
        new DefaultErrorHandler(new FixedBackOff(1000L, FixedBackOff.UNLIMITED_ATTEMPTS)));
    return factory;
  }
}
