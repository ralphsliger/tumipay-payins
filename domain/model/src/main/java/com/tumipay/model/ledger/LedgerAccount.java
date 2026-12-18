package com.tumipay.model.ledger;

import com.tumipay.model.asset.AssetDeployment;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record LedgerAccount(
    UUID id, AccountType type, AssetDeployment deployment, Optional<UUID> merchantId) {

  public LedgerAccount {
    Objects.requireNonNull(id);
    Objects.requireNonNull(type);
    Objects.requireNonNull(deployment);
    Objects.requireNonNull(merchantId);
    if ((type == AccountType.MERCHANT_LIABILITY) != merchantId.isPresent()) {
      throw new LedgerInvariantViolation("Only merchant liability accounts require a merchant");
    }
  }

  public static LedgerAccount custody(UUID id, AssetDeployment deployment) {
    return new LedgerAccount(id, AccountType.CUSTODY_ASSET, deployment, Optional.empty());
  }

  public static LedgerAccount liability(UUID id, UUID merchantId, AssetDeployment deployment) {
    return new LedgerAccount(
        id, AccountType.MERCHANT_LIABILITY, deployment, Optional.of(merchantId));
  }

  public boolean sameAccountAs(LedgerAccount other) {
    return other != null
        && id.equals(other.id)
        && type == other.type
        && merchantId.equals(other.merchantId)
        && deployment.sameDenominationAs(other.deployment);
  }
}
