package com.tumipay.model.ledger;

import java.util.Objects;

public record SettlementAccounts(LedgerAccount custody, LedgerAccount liability) {

  public SettlementAccounts {
    Objects.requireNonNull(custody);
    Objects.requireNonNull(liability);
    if (custody.type() != AccountType.CUSTODY_ASSET
        || liability.type() != AccountType.MERCHANT_LIABILITY
        || !custody.deployment().sameDenominationAs(liability.deployment())) {
      throw new LedgerInvariantViolation(
          "Settlement requires the custody and liability accounts of one deployment");
    }
  }
}
