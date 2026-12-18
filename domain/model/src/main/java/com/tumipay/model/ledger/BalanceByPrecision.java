package com.tumipay.model.ledger;

import com.tumipay.model.asset.AssetDeployment;
import java.math.BigInteger;
import java.util.Objects;
import java.util.UUID;

public record BalanceByPrecision(
    UUID merchantId, String assetCode, int decimals, BigInteger units) {

  public BalanceByPrecision {
    Objects.requireNonNull(merchantId);
    Objects.requireNonNull(units);
    if (assetCode == null || !assetCode.matches("[A-Z][A-Z0-9]{0,15}")) {
      throw new LedgerInvariantViolation("Balance group requires a canonical asset code");
    }
    if (decimals < 0 || decimals > AssetDeployment.MAX_DECIMALS) {
      throw new LedgerInvariantViolation("Balance group decimals are outside supported precision");
    }
    if (units.signum() < 0) {
      throw new LedgerInvariantViolation("Balance group units cannot be negative");
    }
  }
}
