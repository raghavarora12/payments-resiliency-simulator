package com.portfolio.networkclearingprocessor.controller;

import com.portfolio.networkclearingprocessor.model.Patterns;
import com.portfolio.networkclearingprocessor.model.SettlementResponse;
import com.portfolio.networkclearingprocessor.service.ClearingService;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public read endpoints over the settlement store (SPEC.md: {@code queryable via /settlements}).
 * Not reachable through the router (not a merchant-facing concern), but not gated behind the
 * management port either - unlike the chaos admin endpoints, this is ordinary read-only business
 * data.
 */
@RestController
@RequestMapping("/settlements")
@Validated
public class SettlementController {

  private final ClearingService clearingService;

  public SettlementController(ClearingService clearingService) {
    this.clearingService = clearingService;
  }

  @GetMapping
  public ResponseEntity<List<SettlementResponse>> getAllSettlements() {
    List<SettlementResponse> settlements =
        clearingService.getAllSettlements().stream().map(SettlementResponse::from).toList();
    return ResponseEntity.ok(settlements);
  }

  @GetMapping("/{requestId}")
  public ResponseEntity<SettlementResponse> getSettlement(
      @PathVariable @Pattern(regexp = Patterns.UUID) String requestId) {
    return ResponseEntity.ok(SettlementResponse.from(clearingService.getSettlement(requestId)));
  }
}
