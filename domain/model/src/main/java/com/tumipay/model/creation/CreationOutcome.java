package com.tumipay.model.creation;

import java.util.UUID;

public record CreationOutcome(UUID payInId, Status status, long retryAfterSeconds) {

  public enum Status {
    ALLOCATED,
    PERMANENT_FAILURE,
    BUSY,
    RETRYABLE,
    RETRY_EXHAUSTED
  }

  public static CreationOutcome completed(CreationRecord creation) {
    Status status =
        creation.status() == CreationRecord.Status.ALLOCATED
            ? Status.ALLOCATED
            : Status.PERMANENT_FAILURE;
    if (creation.status() == CreationRecord.Status.PENDING) {
      throw new IllegalArgumentException("Creation is not complete");
    }
    return new CreationOutcome(creation.payInId(), status, 0);
  }

  public boolean isCompleted() {
    return status == Status.ALLOCATED || status == Status.PERMANENT_FAILURE;
  }
}
