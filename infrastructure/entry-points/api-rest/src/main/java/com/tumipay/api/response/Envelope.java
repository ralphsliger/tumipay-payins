package com.tumipay.api.response;

public record Envelope<T>(String responseCode, String responseMessage, T payload) {

  public static <T> Envelope<T> success(T payload) {
    return new Envelope<>("000", "Successful operation", payload);
  }
}
