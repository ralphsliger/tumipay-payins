package com.tumipay.model.ledger;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record MerchantBalance(UUID merchantId, String assetCode, int decimals, BigInteger units) {

  public MerchantBalance {
    Objects.requireNonNull(merchantId);
    Objects.requireNonNull(units);
    if (assetCode == null
        || !assetCode.matches("[A-Z][A-Z0-9]{0,15}")
        || decimals < 0
        || decimals > 77
        || units.signum() < 0) {
      throw new LedgerInvariantViolation(
          "Merchant balance requires canonical scope, precision and nonnegative units");
    }
  }

  public static MerchantBalance aggregate(
      UUID merchantId,
      String assetCode,
      int configuredDecimals,
      List<DenominatedBalance> balances) {
    if (configuredDecimals < 0 || configuredDecimals > 77 || balances.size() > 78) {
      throw new LedgerInvariantViolation("Balance projection must have bounded precision groups");
    }
    var snapshot = List.copyOf(balances);
    int outputDecimals = configuredDecimals;
    var precisions = new HashSet<Integer>();
    for (var balance : snapshot) {
      if (!balance.merchantId().equals(merchantId)
          || !balance.assetCode().equals(assetCode)
          || !precisions.add(balance.decimals())) {
        throw new LedgerInvariantViolation(
            "Balance projection must contain distinct groups for one merchant and asset");
      }
      outputDecimals = Math.max(outputDecimals, balance.decimals());
    }
    var total = BigInteger.ZERO;
    for (var balance : snapshot) {
      total =
          total.add(
              balance.units().multiply(BigInteger.TEN.pow(outputDecimals - balance.decimals())));
    }
    return new MerchantBalance(merchantId, assetCode, outputDecimals, total);
  }
}
