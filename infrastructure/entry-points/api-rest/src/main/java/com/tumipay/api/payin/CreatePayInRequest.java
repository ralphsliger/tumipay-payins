package com.tumipay.api.payin;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.util.Map;

@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
final class CreatePayInRequest {

  private String merchantId;
  private String clientOrderId;
  private String expectedAmount;
  private String assetCode;
  private String networkCode;
  private String countryCode;
  private String webhookUrl;
  private Payer payer;
  private String description;
  private Integer expirationMinutes;
  private Map<String, String> metadata;

  String merchantId() {
    return merchantId;
  }

  String clientOrderId() {
    return clientOrderId;
  }

  String expectedAmount() {
    return expectedAmount;
  }

  String assetCode() {
    return assetCode;
  }

  String networkCode() {
    return networkCode;
  }

  String countryCode() {
    return countryCode;
  }

  String webhookUrl() {
    return webhookUrl;
  }

  Payer payer() {
    return payer;
  }

  String description() {
    return description;
  }

  Integer expirationMinutes() {
    return expirationMinutes;
  }

  Map<String, String> metadata() {
    return metadata;
  }

  @JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  static final class Payer {

    private String documentType;
    private String documentNumber;
    private String fullName;
    private String email;
    private String declaredWallet;

    String documentType() {
      return documentType;
    }

    String documentNumber() {
      return documentNumber;
    }

    String fullName() {
      return fullName;
    }

    String email() {
      return email;
    }

    String declaredWallet() {
      return declaredWallet;
    }
  }
}
