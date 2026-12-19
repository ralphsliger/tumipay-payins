package com.tumipay.api.shared;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record Envelope<T>(String responseCode, String responseMessage, T payload) {

  public static <T> Envelope<T> success(T payload) {
    return new Envelope<>("000", "Successful operation", payload);
  }
}
