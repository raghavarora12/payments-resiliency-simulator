package com.portfolio.paymentnetworkauthorizer.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.portfolio.paymentnetworkauthorizer.exception.PaymentNotFoundException;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizationStatus;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeResponse;
import com.portfolio.paymentnetworkauthorizer.service.AuthorizationService;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AuthorizationController.class)
class AuthorizationControllerTest {

  private static final String VALID_REQUEST_ID = "3fa85f64-5717-4562-b3fc-2c963f66afa6";
  private static final String VALID_CORRELATION_ID = "9c858901-8a57-4791-81fe-4c455b099bc9";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private AuthorizationService authorizationService;

  @Test
  void validRequestReturnsTheAuthorizationResult() throws Exception {
    when(authorizationService.authorize(any()))
        .thenReturn(new AuthorizeResponse(AuthorizationStatus.APPROVED, null, Instant.now()));

    mockMvc
        .perform(
            post("/internal/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validRequestBody()))
        .andExpect(status().isOk());
  }

  @Test
  void missingCardTokenIsRejected() throws Exception {
    mockMvc
        .perform(
            post("/internal/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"amount":10.00,"requestId":"%s","region":"region-a","correlationId":"%s"}
                    """
                        .formatted(VALID_REQUEST_ID, VALID_CORRELATION_ID)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void malformedRequestIdIsRejected() throws Exception {
    mockMvc
        .perform(
            post("/internal/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"amount":10.00,"cardToken":"tok_synthetic_4242","requestId":"not-a-uuid","region":"region-a","correlationId":"%s"}
                    """
                        .formatted(VALID_CORRELATION_ID)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void invalidRegionIsRejected() throws Exception {
    mockMvc
        .perform(
            post("/internal/authorize")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"amount":10.00,"cardToken":"tok_synthetic_4242","requestId":"%s","region":"region-z","correlationId":"%s"}
                    """
                        .formatted(VALID_REQUEST_ID, VALID_CORRELATION_ID)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void getExistingAuthorizationReturnsTheStoredResult() throws Exception {
    when(authorizationService.getAuthorization(anyString()))
        .thenReturn(new AuthorizeResponse(AuthorizationStatus.APPROVED, null, Instant.now()));

    mockMvc.perform(get("/internal/authorize/" + VALID_REQUEST_ID)).andExpect(status().isOk());
  }

  @Test
  void getMissingAuthorizationReturnsNotFound() throws Exception {
    when(authorizationService.getAuthorization(VALID_REQUEST_ID))
        .thenThrow(new PaymentNotFoundException(VALID_REQUEST_ID));

    mockMvc
        .perform(get("/internal/authorize/" + VALID_REQUEST_ID))
        .andExpect(status().isNotFound());
  }

  @Test
  void getMalformedIdIsRejected() throws Exception {
    mockMvc.perform(get("/internal/authorize/not-a-uuid")).andExpect(status().isBadRequest());
  }

  private static String validRequestBody() {
    return """
        {"amount":10.00,"cardToken":"tok_synthetic_4242","requestId":"%s","region":"region-a","correlationId":"%s"}
        """
        .formatted(VALID_REQUEST_ID, VALID_CORRELATION_ID);
  }
}
