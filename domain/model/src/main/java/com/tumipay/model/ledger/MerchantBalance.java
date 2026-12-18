package com.tumipay.model.ledger;

import com.tumipay.model.asset.AssetDeployment;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record MerchantBalance(UUID merchantId, String assetCode, int decimals, BigInteger units) {

  private static final int MAX_PRECISION_GROUPS = AssetDeployment.MAX_DECIMALS + 1;

  public MerchantBalance {
    Objects.requireNonNull(merchantId);
    Objects.requireNonNull(units);
    if (assetCode == null || !assetCode.matches("[A-Z][A-Z0-9]{0,15}")) {
      throw new LedgerInvariantViolation("Merchant balance requires a canonical asset code");
    }
    if (decimals < 0 || decimals > AssetDeployment.MAX_DECIMALS) {
      throw new LedgerInvariantViolation(
          "Merchant balance decimals are outside supported precision");
    }
    if (units.signum() < 0) {
      throw new LedgerInvariantViolation("Merchant balance units cannot be negative");
    }
  }

  public static MerchantBalance aggregate(
      UUID merchantId,
      String assetCode,
      int configuredDecimals,
      List<BalanceByPrecision> balances) {
    if (configuredDecimals < 0 || configuredDecimals > AssetDeployment.MAX_DECIMALS) {
      throw new LedgerInvariantViolation(
          "Configured balance decimals are outside supported precision");
    }
    if (balances.size() > MAX_PRECISION_GROUPS) {
      throw new LedgerInvariantViolation(
          "Balance projection exceeds the supported precision groups");
    }
    List<BalanceByPrecision> precisionGroups = List.copyOf(balances);
    int outputDecimals = configuredDecimals;
    Set<Integer> precisions = new HashSet<>();
    for (BalanceByPrecision balance : precisionGroups) {
      if (!balance.merchantId().equals(merchantId)) {
        throw new LedgerInvariantViolation("Balance group belongs to another merchant");
      }
      if (!balance.assetCode().equals(assetCode)) {
        throw new LedgerInvariantViolation("Balance group belongs to another asset");
      }
      if (precisions.contains(balance.decimals())) {
        throw new LedgerInvariantViolation(
            "Balance projection contains duplicate precision groups");
      }
      precisions.add(balance.decimals());
      outputDecimals = Math.max(outputDecimals, balance.decimals());
    }
    BigInteger total = BigInteger.ZERO;
    for (BalanceByPrecision balance : precisionGroups) {
      int additionalDecimals = outputDecimals - balance.decimals();
      BigInteger scaleFactor = BigInteger.TEN.pow(additionalDecimals);
      BigInteger rescaledUnits = balance.units().multiply(scaleFactor);
      total = total.add(rescaledUnits);
    }
    return new MerchantBalance(merchantId, assetCode, outputDecimals, total);
  }
}
