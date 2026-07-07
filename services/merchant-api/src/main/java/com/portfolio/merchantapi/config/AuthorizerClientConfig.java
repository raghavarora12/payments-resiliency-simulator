package com.portfolio.merchantapi.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Wiring for the REST call to payment-network-authorizer: a {@link RestClient} with explicit
 * connect/read timeouts.
 *
 * <p>The read timeout is what actually bounds a hung call - see {@code AuthorizerClient}'s class
 * Javadoc for why that job is done here rather than via a Resilience4j {@code @TimeLimiter}.
 */
@Configuration
public class AuthorizerClientConfig {

  @Bean
  public RestClient authorizerRestClient(
      RestClient.Builder builder,
      @Value("${merchant-api.authorizer.base-url}") String baseUrl,
      @Value("${merchant-api.authorizer.connect-timeout}") Duration connectTimeout,
      @Value("${merchant-api.authorizer.read-timeout}") Duration readTimeout) {
    JdkClientHttpRequestFactory requestFactory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(connectTimeout).build());
    requestFactory.setReadTimeout(readTimeout);
    return builder.baseUrl(baseUrl).requestFactory(requestFactory).build();
  }
}
