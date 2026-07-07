package com.portfolio.networkclearingprocessor.controller;

import com.portfolio.networkclearingprocessor.service.MockClearingNetworkClient;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.stereotype.Component;

/**
 * Chaos-injection admin endpoint (PLAN.md D7): {@code chaos.sh --fail-clearing}/{@code
 * --restore-clearing} flip {@link MockClearingNetworkClient}'s {@code AtomicBoolean} toggle - not a
 * container restart, which would wipe in-memory/DB state and defeat the demo.
 *
 * <p>An actuator {@code @Endpoint} rather than a plain {@code @RestController}, same isolation
 * reasoning as payment-network-authorizer's {@code ChaosEndpoint}: only actuator endpoints are
 * served on the separate management port (application.yml), never the public business port.
 */
@Component
@Endpoint(id = "chaos")
public class ChaosEndpoint {

  private final MockClearingNetworkClient mockClearingNetworkClient;

  public ChaosEndpoint(MockClearingNetworkClient mockClearingNetworkClient) {
    this.mockClearingNetworkClient = mockClearingNetworkClient;
  }

  @WriteOperation
  public String toggle(@Selector String action) {
    boolean forced =
        switch (action) {
          case "fail-clearing" -> true;
          case "restore-clearing" -> false;
          default -> throw new IllegalArgumentException("Unknown chaos action: " + action);
        };
    mockClearingNetworkClient.setForcedFailure(forced);
    return "chaos: %s applied (mock clearing network forced-failure now %s)"
        .formatted(action, forced);
  }
}
