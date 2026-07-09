package com.portfolio.merchantapi.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.portfolio.merchantapi.exception.AuthorizationTimeoutException;
import com.portfolio.merchantapi.exception.AuthorizationUnavailableException;
import com.portfolio.merchantapi.exception.PaymentNotFoundException;
import com.portfolio.merchantapi.exception.PaymentProcessingException;
import com.portfolio.merchantapi.model.AuthorizeRequest;
import com.portfolio.merchantapi.model.AuthorizeResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.ConnectException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Plain unit test against a {@link MockRestServiceServer}-backed {@link RestClient} - verifies
 * AuthorizerClient's HTTP-status-to-exception translation, not Resilience4j's annotation wiring
 * (which is config, not logic; the demo's chaos.sh script is what proves that end-to-end).
 */
class AuthorizerClientTest {

  private static final String BASE_URL = "http://payment-network-authorizer:8090";

  private MockRestServiceServer mockServer;
  private AuthorizerClient authorizerClient;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
    mockServer = MockRestServiceServer.bindTo(builder).build();
    authorizerClient = new AuthorizerClient(builder.build());
  }

  @Test
  void authorizeReturnsTheDecodedResponseOnSuccess() {
    mockServer
        .expect(requestTo(BASE_URL + "/internal/authorize"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withSuccess(
                "{\"result\":\"APPROVED\",\"reason\":null,\"timestamp\":\"2026-07-07T12:00:00Z\"}",
                MediaType.APPLICATION_JSON));

    AuthorizeResponse response =
        authorizerClient.authorize(
            new AuthorizeRequest(
                new BigDecimal("10.00"), "tok_synthetic_4242", "req-1", "region-a", "corr-1"));

    assertThat(response.result().name()).isEqualTo("APPROVED");
  }

  @Test
  void getAuthorizationTranslates404ToPaymentNotFound() {
    mockServer
        .expect(requestTo(BASE_URL + "/internal/authorize/req-missing"))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertThatThrownBy(() -> authorizerClient.getAuthorization("req-missing"))
        .isInstanceOf(PaymentNotFoundException.class);
  }

  @Test
  void authorizeTranslates503ToAuthorizationUnavailable() {
    mockServer
        .expect(requestTo(BASE_URL + "/internal/authorize"))
        .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
    AuthorizeRequest request =
        new AuthorizeRequest(
            new BigDecimal("10.00"), "tok_synthetic_4242", "req-2", "region-a", "corr-2");

    assertThatThrownBy(() -> authorizerClient.authorize(request))
        .isInstanceOf(AuthorizationUnavailableException.class);
  }

  @Test
  void authorizeTranslatesAnUnexpectedServerErrorToGenericProcessingFailure() {
    mockServer.expect(requestTo(BASE_URL + "/internal/authorize")).andRespond(withServerError());
    AuthorizeRequest request =
        new AuthorizeRequest(
            new BigDecimal("10.00"), "tok_synthetic_4242", "req-3", "region-a", "corr-3");

    assertThatThrownBy(() -> authorizerClient.authorize(request))
        .isInstanceOf(PaymentProcessingException.class);
  }

  @Test
  void authorizeTranslatesAConnectionFailureToAuthorizationUnavailable() {
    mockServer
        .expect(requestTo(BASE_URL + "/internal/authorize"))
        .andRespond(
            request -> {
              throw new ConnectException("Connection refused");
            });
    AuthorizeRequest request =
        new AuthorizeRequest(
            new BigDecimal("10.00"), "tok_synthetic_4242", "req-4", "region-a", "corr-4");

    assertThatThrownBy(() -> authorizerClient.authorize(request))
        .isInstanceOf(AuthorizationUnavailableException.class);
  }

  @Test
  void getAuthorizationReturnsTheDecodedResponseOnSuccess() {
    mockServer
        .expect(requestTo(BASE_URL + "/internal/authorize/req-5"))
        .andRespond(
            withSuccess(
                "{\"result\":\"DECLINED\",\"reason\":\"MOCK_NETWORK_DECLINED\","
                    + "\"timestamp\":\"2026-07-07T12:00:00Z\"}",
                MediaType.APPLICATION_JSON));

    AuthorizeResponse response = authorizerClient.getAuthorization("req-5");

    assertThat(response.result().name()).isEqualTo("DECLINED");
  }

  @Test
  void getAuthorizationTranslatesANonNotFoundErrorToPaymentProcessingFailure() {
    mockServer
        .expect(requestTo(BASE_URL + "/internal/authorize/req-6"))
        .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

    assertThatThrownBy(() -> authorizerClient.getAuthorization("req-6"))
        .isInstanceOf(AuthorizationUnavailableException.class);
  }

  @Test
  void getAuthorizationTranslatesATimeoutToAuthorizationTimeout() {
    mockServer
        .expect(requestTo(BASE_URL + "/internal/authorize/req-7"))
        .andRespond(
            request -> {
              throw new IOException("Read timed out");
            });

    assertThatThrownBy(() -> authorizerClient.getAuthorization("req-7"))
        .isInstanceOf(AuthorizationTimeoutException.class);
  }
}
