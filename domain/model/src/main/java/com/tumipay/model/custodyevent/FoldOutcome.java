package com.tumipay.model.custodyevent;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.transfer.OnChainTransfer;
import java.util.Objects;
import java.util.Optional;

public record FoldOutcome(
    EventDisposition disposition,
    Optional<OnChainTransfer> projection,
    Optional<PayInChange> change) {

  public FoldOutcome {
    Objects.requireNonNull(disposition);
    Objects.requireNonNull(projection);
    Objects.requireNonNull(change);
    if (disposition != EventDisposition.APPLIED && projection.isPresent()) {
      throw new DomainRuleViolation("Only applied observations update a transfer projection");
    }
  }

  public static FoldOutcome without(EventDisposition disposition) {
    return new FoldOutcome(disposition, Optional.empty(), Optional.empty());
  }
}
