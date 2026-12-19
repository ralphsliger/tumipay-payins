package com.tumipay.api.shared;

import com.tumipay.model.exception.ApplicationProblem;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class RequestValues {
  public static final String CORRELATION_HEADER = "X-Correlation-Id";
  static final String CORRELATION_ATTRIBUTE = RequestValues.class.getName() + ".correlation";
  private static final Pattern SAFE_CORRELATION = Pattern.compile("[A-Za-z0-9._:-]{1,64}");

  private RequestValues() {}

  public static UUID identifier(String value, String field) {
    if (value == null
        || !value.matches(
            "[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}")) {
      throw ApplicationProblem.invalid(field);
    }
    return UUID.fromString(value);
  }

  public static int limit(String value) {
    if (value == null) {
      return 20;
    }
    if (!value.matches("[1-9][0-9]{0,2}")) {
      throw ApplicationProblem.invalid("limit");
    }
    int limit = Integer.parseInt(value);
    if (limit > 100) {
      throw ApplicationProblem.invalid("limit");
    }
    return limit;
  }

  public static void query(HttpServletRequest request, Set<String> permitted) {
    for (Map.Entry<String, String[]> entry : request.getParameterMap().entrySet()) {
      if (!permitted.contains(entry.getKey()) || entry.getValue().length != 1) {
        throw ApplicationProblem.invalid("query");
      }
    }
  }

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
}
