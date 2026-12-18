package com.tumipay.api.payin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

final class ApiErrors {
  private ApiErrors() {}

  static PayInApiMapper.Envelope<Payload> envelope(
      String code,
      String message,
      String error,
      String correlationId,
      UUID payInId,
      List<String> fields) {
    return new PayInApiMapper.Envelope<>(
        code, message, new Payload(error, correlationId, payInId, fields));
  }

  record Payload(
      String error,
      @JsonProperty("correlation_id") String correlationId,
      @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("pay_in_id") UUID payInId,
      List<String> fields) {}
}
