package com.tumipay.model.custodyevent;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import java.util.Objects;
import java.util.Optional;

public record TransferGuard(
    TransferIdentity identity,
    Optional<TransferFacts> originalFacts,
    boolean reorganized,
    boolean conflicting) {

  public TransferGuard {
    Objects.requireNonNull(identity);
    Objects.requireNonNull(originalFacts);
    originalFacts.ifPresent(
        facts -> {
          if (!facts.identity().equals(identity)) {
            throw new DomainRuleViolation("Guard facts belong to another transfer");
          }
        });
  }
}
