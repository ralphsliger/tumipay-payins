package com.tumipay.model.transfer;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record CanonicalTransfer(OnChainTransfer transfer, Optional<UUID> originalOwnerId) {

  public CanonicalTransfer {
    Objects.requireNonNull(transfer);
    Objects.requireNonNull(originalOwnerId);
  }
}
