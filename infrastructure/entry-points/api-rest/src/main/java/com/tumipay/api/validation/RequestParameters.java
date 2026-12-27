package com.tumipay.api.validation;

import com.tumipay.model.exception.ApplicationProblem;
import java.util.UUID;
import java.util.regex.Pattern;

public final class RequestParameters {

  private static final Pattern ASSET_CODE = Pattern.compile("[A-Z][A-Z0-9]{0,15}");

  private RequestParameters() {}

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

  public static String assetCode(String value) {
    if (!ASSET_CODE.matcher(value).matches()) {
      throw ApplicationProblem.invalid("asset_code");
    }
    return value;
  }
}
