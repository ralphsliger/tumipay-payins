package com.tumipay.api.request;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
public final class CustodyEventRequest {

  private static final String ADDRESS = "^0x[0-9a-fA-F]{40}$";

  @NotNull
  @Size(min = 1, max = 128)
  private String eventId;

  @NotNull
  @Pattern(regexp = "^(TRANSFER_DETECTED|CONFIRMATIONS_UPDATED|TRANSFER_REORGED)$")
  private String eventType;

  @NotNull
  @Size(min = 1, max = 32)
  @Pattern(regexp = "^[A-Z][A-Z0-9_]*$")
  private String networkCode;

  @NotNull
  @Pattern(regexp = "^0x[0-9a-fA-F]{64}$")
  private String txHash;

  @NotNull
  @Min(0)
  private Integer logIndex;

  @NotNull
  @Pattern(regexp = ADDRESS)
  private String fromAddress;

  @NotNull
  @Pattern(regexp = ADDRESS)
  private String toAddress;

  @Size(min = 1, max = 32)
  private String assetCode;

  @Pattern(regexp = ADDRESS)
  private String tokenContract;

  @NotNull
  @Size(max = 78)
  @Pattern(regexp = "^[1-9][0-9]{0,77}$")
  private String amount;

  @NotNull
  @Size(max = 19)
  @Pattern(regexp = "^(0|[1-9][0-9]{0,18})$")
  private String blockNumber;

  @NotNull
  @Min(0)
  private Integer confirmations;

  @NotNull
  @Size(max = 64)
  private String occurredAt;

  @NotNull
  @Size(max = 64)
  private String eventAt;

  public String eventId() {
    return eventId;
  }

  public String eventType() {
    return eventType;
  }

  public String networkCode() {
    return networkCode;
  }

  public String txHash() {
    return txHash;
  }

  public int logIndex() {
    return logIndex;
  }

  public String fromAddress() {
    return fromAddress;
  }

  public String toAddress() {
    return toAddress;
  }

  public String assetCode() {
    return assetCode;
  }

  public String tokenContract() {
    return tokenContract;
  }

  public String amount() {
    return amount;
  }

  public String blockNumber() {
    return blockNumber;
  }

  public int confirmations() {
    return confirmations;
  }

  public String occurredAt() {
    return occurredAt;
  }

  public String eventAt() {
    return eventAt;
  }
}
