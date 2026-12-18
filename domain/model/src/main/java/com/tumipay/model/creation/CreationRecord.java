package com.tumipay.model.creation;

import java.util.UUID;

public record CreationRecord(
    UUID payInId,
    String fingerprint,
    int normalizationVersion,
    int expirationMinutes,
    Status status) {

  public enum Status {
    PENDING,
    ALLOCATED,
    PERMANENT_FAILURE
  }
}
