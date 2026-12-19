package com.tumipay.api.response;

import java.util.List;
import java.util.UUID;

public final class ApiErrors {
  private ApiErrors() {}

  public static Envelope<ErrorResponse> envelope(
      String code,
      String message,
      String error,
      String correlationId,
      UUID payInId,
      List<String> fields) {
    return new Envelope<>(code, message, new ErrorResponse(error, correlationId, payInId, fields));
  }
}
