package com.tumipay.model.ledger;

import com.tumipay.model.money.MinorUnits;
import java.util.Objects;

public record LedgerPosting(LedgerAccount account, PostingSide side, MinorUnits amount) {

  public LedgerPosting {
    Objects.requireNonNull(account);
    Objects.requireNonNull(side);
    Objects.requireNonNull(amount);
  }

  public LedgerPosting opposite() {
    return new LedgerPosting(account, side.opposite(), amount);
  }
}
