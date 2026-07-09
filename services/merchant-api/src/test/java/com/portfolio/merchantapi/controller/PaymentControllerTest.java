package com.portfolio.merchantapi.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.portfolio.merchantapi.model.AuthorizationStatus;
import com.portfolio.merchantapi.model.PaymentResponse;
import com.portfolio.merchantapi.service.PaymentService;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Verifies request validation at the HTTP boundary - PaymentService itself is mocked out. */
@WebMvcTest(PaymentController.class)
class PaymentControllerTest {

  private static final String VALID_REQUEST_ID = "3fa85f64-5717-4562-b3fc-2c963f66afa6";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private PaymentService paymentService;

  @Test
  void validRequestReturnsTheAuthorizationResult() throws Exception {
    when(paymentService.createPayment(any(), anyString(), any()))
        .thenReturn(
            new PaymentResponse(
                VALID_REQUEST_ID, AuthorizationStatus.APPROVED, null, Instant.now(), "corr-1"));

    mockMvc
        .perform(
            post("/payments")
                .header("Request-Id", VALID_REQUEST_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":10.00,\"cardToken\":\"tok_synthetic_4242\"}"))
        .andExpect(status().isOk());
  }

  @Test
  void missingRequestIdHeaderIsRejected() throws Exception {
    mockMvc
        .perform(
            post("/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":10.00,\"cardToken\":\"tok_synthetic_4242\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void malformedRequestIdHeaderIsRejected() throws Exception {
    mockMvc
        .perform(
            post("/payments")
                .header("Request-Id", "not-a-uuid")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":10.00,\"cardToken\":\"tok_synthetic_4242\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void nonPositiveAmountIsRejected() throws Exception {
    mockMvc
        .perform(
            post("/payments")
                .header("Request-Id", VALID_REQUEST_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":0,\"cardToken\":\"tok_synthetic_4242\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void malformedPathIdOnGetIsRejected() throws Exception {
    mockMvc.perform(get("/payments/not-a-uuid")).andExpect(status().isBadRequest());
  }

  @Test
  void validGetRequestReturnsTheStoredResult() throws Exception {
    when(paymentService.getPayment(anyString(), any()))
        .thenReturn(
            new PaymentResponse(
                VALID_REQUEST_ID, AuthorizationStatus.APPROVED, null, Instant.now(), "corr-1"));

    mockMvc.perform(get("/payments/" + VALID_REQUEST_ID)).andExpect(status().isOk());
  }
}
