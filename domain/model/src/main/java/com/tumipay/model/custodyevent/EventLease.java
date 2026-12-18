package com.tumipay.model.custodyevent;

import com.tumipay.model.exception.DomainRuleViolation;
import java.util.Objects;
import java.util.UUID;

public record EventLease(UUID receiptId, UUID token, int attempts) {

  public EventLease {
    Objects.requireNonNull(receiptId);
    Objects.requireNonNull(token);
    if (attempts < 1) {
      throw new DomainRuleViolation("A claimed event has at least one attempt");
    }
  }
}
