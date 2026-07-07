package com.portfolio.merchantapi.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Assigns every request a correlation id - reused from the {@value #HEADER} request header if the
 * caller supplied one, otherwise generated - so one payment's journey can be traced end-to-end
 * across merchant-api, payment-network-authorizer, and network-clearing-processor logs (per
 * SPEC.md). Stored in MDC for structured logging and echoed back on the response header.
 */
@Component
public class CorrelationIdFilter extends OncePerRequestFilter {

  public static final String HEADER = "X-Correlation-Id";
  public static final String MDC_KEY = "correlationId";

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    String correlationId = request.getHeader(HEADER);
    if (correlationId == null || correlationId.isBlank()) {
      correlationId = UUID.randomUUID().toString();
    }
    MDC.put(MDC_KEY, correlationId);
    response.setHeader(HEADER, correlationId);
    try {
      filterChain.doFilter(request, response);
    } finally {
      // Guarantees cleanup even if a downstream filter/handler throws - a Tomcat worker thread
      // is reused across requests, so a leaked MDC value would bleed into the next request's logs.
      MDC.remove(MDC_KEY);
    }
  }
}
