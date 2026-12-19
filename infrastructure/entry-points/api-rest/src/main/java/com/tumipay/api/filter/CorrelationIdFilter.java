package com.tumipay.api.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class CorrelationIdFilter extends OncePerRequestFilter {

  public static final String CORRELATION_HEADER = "X-Correlation-Id";
  static final String LOG_KEY = "correlation_id";
  private static final String CORRELATION_ATTRIBUTE =
      "com.tumipay.api.filter.CorrelationIdFilter.correlation";
  private static final Pattern SAFE_CORRELATION = Pattern.compile("[A-Za-z0-9._:-]{1,64}");

  public static String correlation(HttpServletRequest request) {
    if (request.getAttribute(CORRELATION_ATTRIBUTE) instanceof String resolved) {
      return resolved;
    }
    String provided = request.getHeader(CORRELATION_HEADER);
    if (provided != null && SAFE_CORRELATION.matcher(provided).matches()) {
      return provided;
    }
    return UUID.randomUUID().toString();
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    String correlationId = correlation(request);
    request.setAttribute(CORRELATION_ATTRIBUTE, correlationId);
    response.setHeader(CORRELATION_HEADER, correlationId);
    MDC.put(LOG_KEY, correlationId);
    try {
      chain.doFilter(request, response);
    } finally {
      MDC.remove(LOG_KEY);
    }
  }
}
