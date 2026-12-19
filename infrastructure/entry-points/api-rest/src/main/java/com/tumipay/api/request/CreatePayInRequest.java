package com.tumipay.api.request;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import java.util.Map;

@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
public final class CreatePayInRequest {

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

  public String merchantId() {
    return merchantId;
  }

  public String clientOrderId() {
    return clientOrderId;
  }

  public String expectedAmount() {
    return expectedAmount;
  }

  public String assetCode() {
    return assetCode;
  }

  public String networkCode() {
    return networkCode;
  }

  public String countryCode() {
    return countryCode;
  }

  public String webhookUrl() {
    return webhookUrl;
  }

  public Payer payer() {
    return payer;
  }

  public String description() {
    return description;
  }

  public Integer expirationMinutes() {
    return expirationMinutes;
  }

  public Map<String, String> metadata() {
    return metadata;
  }

  @JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
  public static final class Payer {

    private String documentType;
    private String documentNumber;
    private String fullName;
    private String email;
    private String declaredWallet;

    public String documentType() {
      return documentType;
    }

    public String documentNumber() {
      return documentNumber;
    }

    public String fullName() {
      return fullName;
    }

    public String email() {
      return email;
    }

    public String declaredWallet() {
      return declaredWallet;
    }
  }
}
