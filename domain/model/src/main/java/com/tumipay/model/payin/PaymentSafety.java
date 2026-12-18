package com.tumipay.model.payin;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.transfer.TransferIdentity;
import java.util.Objects;
import java.util.UUID;

public record PaymentSafety(
    UUID payInId, TransferIdentity transfer, UUID deploymentId, Status status) {

  public enum Status {
    CLEAR,
    PENDING_OBSERVATIONS,
    CONFLICTED,
    REORGED
  }

  public PaymentSafety {
    Objects.requireNonNull(payInId);
    Objects.requireNonNull(transfer);
    Objects.requireNonNull(deploymentId);
    Objects.requireNonNull(status);
  }

  public void requireScope(UUID orderId, TransferIdentity identity, UUID deployment) {
    if (!payInId.equals(orderId)
        || !transfer.equals(identity)
        || !deploymentId.equals(deployment)) {
      throw new DomainRuleViolation("Safety evidence belongs to another payment scope");
    }
  }
}
