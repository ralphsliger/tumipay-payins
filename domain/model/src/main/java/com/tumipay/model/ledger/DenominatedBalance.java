package com.tumipay.model.ledger;

import java.math.BigInteger;
import java.util.Objects;
import java.util.UUID;

public record DenominatedBalance(
    UUID merchantId, String assetCode, int decimals, BigInteger units) {

  public DenominatedBalance {
    Objects.requireNonNull(merchantId);
    Objects.requireNonNull(units);
    if (assetCode == null
        || !assetCode.matches("[A-Z][A-Z0-9]{0,15}")
        || decimals < 0
        || decimals > 77
        || units.signum() < 0) {
      throw new LedgerInvariantViolation(
          "Liability net requires canonical scope, precision and nonnegative units");
    }
  }
}
