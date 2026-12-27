package com.tumipay.persistence.projection;

import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

public record StoredReceipt(
    UUID receiptId,
    String eventId,
    Instant receivedAt,
    byte[] bodyHash,
    TransferIdentity identity,
    Optional<String> routingAddress) {

  public boolean hasBody(byte[] hash) {
    return Arrays.equals(bodyHash, hash);
  }

  public CustodyReceipt as(CustodyReceipt.Outcome outcome) {
    return new CustodyReceipt(receiptId, eventId, receivedAt, outcome);
  }
}
