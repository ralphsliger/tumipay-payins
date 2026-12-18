package com.tumipay.model.payin;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.transfer.TransferIdentity;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record SettlementReference(
    UUID entryId, TransferIdentity transfer, Optional<UUID> reversalEntryId) {

  public SettlementReference {
    Objects.requireNonNull(entryId);
    Objects.requireNonNull(transfer);
    Objects.requireNonNull(reversalEntryId);
    if (reversalEntryId.filter(entryId::equals).isPresent()) {
      throw new DomainRuleViolation("Settlement and reversal identities must differ");
    }
  }

  public SettlementReference reversedBy(UUID reversalId) {
    if (reversalEntryId.isPresent()) {
      throw new DomainRuleViolation("Settlement is already reversed");
    }
    return new SettlementReference(entryId, transfer, Optional.of(reversalId));
  }
}
