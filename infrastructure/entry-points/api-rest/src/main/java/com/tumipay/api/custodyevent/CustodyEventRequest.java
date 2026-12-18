package com.tumipay.api.custodyevent;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
final class CustodyEventRequest {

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

  String eventId() {
    return eventId;
  }

  String eventType() {
    return eventType;
  }

  String networkCode() {
    return networkCode;
  }

  String txHash() {
    return txHash;
  }

  int logIndex() {
    return logIndex;
  }

  String fromAddress() {
    return fromAddress;
  }

  String toAddress() {
    return toAddress;
  }

  String assetCode() {
    return assetCode;
  }

  String tokenContract() {
    return tokenContract;
  }

  String amount() {
    return amount;
  }

  String blockNumber() {
    return blockNumber;
  }

  int confirmations() {
    return confirmations;
  }

  String occurredAt() {
    return occurredAt;
  }

  String eventAt() {
    return eventAt;
  }
}
