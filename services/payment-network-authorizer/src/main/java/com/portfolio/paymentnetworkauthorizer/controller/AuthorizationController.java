package com.portfolio.paymentnetworkauthorizer.controller;

import com.portfolio.paymentnetworkauthorizer.model.AuthorizeRequest;
import com.portfolio.paymentnetworkauthorizer.model.AuthorizeResponse;
import com.portfolio.paymentnetworkauthorizer.model.Patterns;
import com.portfolio.paymentnetworkauthorizer.service.AuthorizationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal authorization contract consumed by merchant-api - see
 * docs/api/payment-network-authorizer.openapi.yaml, the contract of record. Not reachable through
 * the router.
 */
@RestController
@RequestMapping("/internal/authorize")
@Validated
public class AuthorizationController {

  private final AuthorizationService authorizationService;

  public AuthorizationController(AuthorizationService authorizationService) {
    this.authorizationService = authorizationService;
  }

  @PostMapping
  public ResponseEntity<AuthorizeResponse> authorize(@Valid @RequestBody AuthorizeRequest request) {
    return ResponseEntity.ok(authorizationService.authorize(request));
  }

  @GetMapping("/{requestId}")
  public ResponseEntity<AuthorizeResponse> getAuthorization(
      @PathVariable @Pattern(regexp = Patterns.UUID) String requestId) {
    return ResponseEntity.ok(authorizationService.getAuthorization(requestId));
  }
}
