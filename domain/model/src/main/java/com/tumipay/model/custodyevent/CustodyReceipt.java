package com.tumipay.model.custodyevent;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record CustodyReceipt(UUID receiptId, String eventId, Instant acceptedAt, Outcome outcome) {

  public enum Outcome {
    ACCEPTED,
    REPLAYED,
    CONFLICT
  }

  public CustodyReceipt {
    Objects.requireNonNull(receiptId);
    Objects.requireNonNull(eventId);
    Objects.requireNonNull(acceptedAt);
    Objects.requireNonNull(outcome);
  }
}
