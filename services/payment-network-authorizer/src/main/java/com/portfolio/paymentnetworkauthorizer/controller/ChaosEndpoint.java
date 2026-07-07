package com.portfolio.paymentnetworkauthorizer.controller;

import com.portfolio.paymentnetworkauthorizer.service.MockAuthNetworkClient;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.stereotype.Component;

/**
 * Chaos-injection admin endpoint (PLAN.md D7): {@code chaos.sh --fail-auth}/{@code --restore-auth}
 * flip {@link MockAuthNetworkClient}'s {@code AtomicBoolean} toggle - not a container restart,
 * which would wipe in-memory/DB state and defeat the demo.
 *
 * <p>An actuator {@code @Endpoint} rather than a plain {@code @RestController}: only actuator
 * endpoints are served on the separate management port (application.yml), and this must never be
 * reachable from the public business port. {@code management.endpoints.web.base-path=/} and {@code
 * path-mapping.chaos=admin/chaos} (application.yml) map it to exactly {@code POST
 * /admin/chaos/{action}}, per SPEC.md's chaos.sh command list.
 */
@Component
@Endpoint(id = "chaos")
public class ChaosEndpoint {

  private final MockAuthNetworkClient mockAuthNetworkClient;

  public ChaosEndpoint(MockAuthNetworkClient mockAuthNetworkClient) {
    this.mockAuthNetworkClient = mockAuthNetworkClient;
  }

  @WriteOperation
  public String toggle(@Selector String action) {
    boolean forced =
        switch (action) {
          case "fail-auth" -> true;
          case "restore-auth" -> false;
          default -> throw new IllegalArgumentException("Unknown chaos action: " + action);
        };
    mockAuthNetworkClient.setForcedFailure(forced);
    return "chaos: %s applied (mock auth network forced-failure now %s)".formatted(action, forced);
  }
}
