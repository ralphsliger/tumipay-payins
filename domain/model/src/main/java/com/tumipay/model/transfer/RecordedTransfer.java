package com.tumipay.model.transfer;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record RecordedTransfer(OnChainTransfer transfer, Optional<UUID> originalPayInId) {

  public RecordedTransfer {
    Objects.requireNonNull(transfer);
    Objects.requireNonNull(originalPayInId);
  }
}
