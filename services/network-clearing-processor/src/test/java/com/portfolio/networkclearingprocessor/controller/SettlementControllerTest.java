package com.portfolio.networkclearingprocessor.controller;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.portfolio.networkclearingprocessor.exception.SettlementNotFoundException;
import com.portfolio.networkclearingprocessor.exception.SettlementStoreUnavailableException;
import com.portfolio.networkclearingprocessor.model.SettlementEntity;
import com.portfolio.networkclearingprocessor.model.SettlementStatus;
import com.portfolio.networkclearingprocessor.service.ClearingService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(SettlementController.class)
class SettlementControllerTest {

  private static final String VALID_REQUEST_ID = "3fa85f64-5717-4562-b3fc-2c963f66afa6";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private ClearingService clearingService;

  @Test
  void listSettlementsReturnsOk() throws Exception {
    when(clearingService.getAllSettlements()).thenReturn(List.of(sampleSettlement()));

    mockMvc.perform(get("/settlements")).andExpect(status().isOk());
  }

  @Test
  void getExistingSettlementReturnsOk() throws Exception {
    when(clearingService.getSettlement(VALID_REQUEST_ID)).thenReturn(sampleSettlement());

    mockMvc.perform(get("/settlements/" + VALID_REQUEST_ID)).andExpect(status().isOk());
  }

  @Test
  void getMissingSettlementReturnsNotFound() throws Exception {
    when(clearingService.getSettlement(VALID_REQUEST_ID))
        .thenThrow(new SettlementNotFoundException(VALID_REQUEST_ID));

    mockMvc.perform(get("/settlements/" + VALID_REQUEST_ID)).andExpect(status().isNotFound());
  }

  @Test
  void getMalformedIdIsRejected() throws Exception {
    mockMvc.perform(get("/settlements/not-a-uuid")).andExpect(status().isBadRequest());
  }

  @Test
  void getSettlementUnavailableReturnsServiceUnavailable() throws Exception {
    when(clearingService.getSettlement(anyString()))
        .thenThrow(new SettlementStoreUnavailableException("db down", new RuntimeException()));

    mockMvc
        .perform(get("/settlements/" + VALID_REQUEST_ID))
        .andExpect(status().isServiceUnavailable());
  }

  private static SettlementEntity sampleSettlement() {
    return new SettlementEntity(
        VALID_REQUEST_ID,
        "9c858901-8a57-4791-81fe-4c455b099bc9",
        "region-a",
        new BigDecimal("10.00"),
        SettlementStatus.CLEARED,
        null,
        Instant.now(),
        Instant.now());
  }
}
