package com.tumipay.model.transfer;

import com.tumipay.model.exception.DomainRuleViolation;
import java.util.Objects;

public record TransferChange(OnChainTransfer before, OnChainTransfer after) {

  public TransferChange {
    Objects.requireNonNull(before);
    Objects.requireNonNull(after);
    if (!before.facts().matches(after.facts())
        || after.confirmations() < before.confirmations()
        || after.lastEventAt().isBefore(before.lastEventAt())
        || (before.isReorganized() && !after.isReorganized())
        || (before.hasConflictingFacts() && !after.hasConflictingFacts())) {
      throw new DomainRuleViolation("Transfer change cannot replace facts or regress safety state");
    }
  }

  public boolean becameReorganized() {
    return !before.isReorganized() && after.isReorganized();
  }
}
