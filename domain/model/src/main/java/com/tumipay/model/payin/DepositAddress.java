package com.tumipay.model.payin;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.transfer.ChainAddress;
import java.util.Objects;
import java.util.UUID;

public record DepositAddress(UUID payInId, String providerCode, ChainAddress address) {

  public DepositAddress {
    Objects.requireNonNull(payInId);
    Objects.requireNonNull(address);
    if (providerCode == null || providerCode.isBlank() || providerCode.length() > 64) {
      throw new DomainRuleViolation("Custody provider identifier must be present and bounded");
    }
  }
}
