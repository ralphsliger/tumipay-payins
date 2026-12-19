package com.tumipay.api.shared;

import com.tumipay.model.creation.CreationProblem;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class RequestValues {
  private RequestValues() {}

  public static UUID identifier(String value, String field) {
    if (value == null
        || !value.matches(
            "[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}")) {
      throw CreationProblem.invalid(field);
    }
    return UUID.fromString(value);
  }

  public static int limit(String value) {
    if (value == null) {
      return 20;
    }
    if (!value.matches("[1-9][0-9]{0,2}")) {
      throw CreationProblem.invalid("limit");
    }
    int limit = Integer.parseInt(value);
    if (limit > 100) {
      throw CreationProblem.invalid("limit");
    }
    return limit;
  }

  public static void query(HttpServletRequest request, Set<String> permitted) {
    for (Map.Entry<String, String[]> entry : request.getParameterMap().entrySet()) {
      if (!permitted.contains(entry.getKey()) || entry.getValue().length != 1) {
        throw CreationProblem.invalid("query");
      }
    }
  }

  public static String correlation(HttpServletRequest request) {
    String provided = request.getHeader("X-Correlation-Id");
    if (provided != null && provided.matches("[A-Za-z0-9._:-]{1,64}")) {
      return provided;
    }
    return UUID.randomUUID().toString();
  }
}
