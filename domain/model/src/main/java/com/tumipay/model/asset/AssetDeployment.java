package com.tumipay.model.asset;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.money.MinorUnits;
import java.util.Objects;
import java.util.UUID;

public record AssetDeployment(
    UUID id,
    String assetCode,
    String networkCode,
    String tokenIdentifier,
    int deploymentVersion,
    int decimals,
    MinorUnits maximumAmount) {

  public static final int MAX_DECIMALS = 77;

  public AssetDeployment {
    Objects.requireNonNull(id);
    Objects.requireNonNull(maximumAmount);
    validateIdentifiers(assetCode, networkCode, tokenIdentifier);
    if (deploymentVersion < 1) {
      throw new DomainRuleViolation("Deployment version must be positive");
    }
    if (decimals < 0 || decimals > MAX_DECIMALS) {
      throw new DomainRuleViolation("Deployment decimals must be between 0 and " + MAX_DECIMALS);
    }
  }

  private static void validateIdentifiers(
      String assetCode, String networkCode, String tokenIdentifier) {
    if (assetCode == null || !assetCode.matches("[A-Z][A-Z0-9]{0,15}")) {
      throw new DomainRuleViolation("Asset code must be a canonical registry identifier");
    }
    if (networkCode == null || !networkCode.matches("[A-Z][A-Z0-9_]{0,31}")) {
      throw new DomainRuleViolation("Network code must be a canonical registry identifier");
    }
    if (tokenIdentifier == null || tokenIdentifier.isBlank() || tokenIdentifier.length() > 128) {
      throw new DomainRuleViolation("Token identifier must be present and bounded");
    }
  }

  public void requireAllowedAmount(MinorUnits amount) {
    if (amount.compareTo(maximumAmount) > 0) {
      throw new DomainRuleViolation("Amount exceeds the deployment limit");
    }
  }

  public boolean sameDenominationAs(AssetDeployment other) {
    return other != null
        && id.equals(other.id)
        && assetCode.equals(other.assetCode)
        && networkCode.equals(other.networkCode)
        && tokenIdentifier.equals(other.tokenIdentifier)
        && deploymentVersion == other.deploymentVersion
        && decimals == other.decimals;
  }
}
