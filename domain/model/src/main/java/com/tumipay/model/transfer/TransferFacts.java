package com.tumipay.model.transfer;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.time.TimestampPrecision;
import java.time.Instant;
import java.util.Objects;

public record TransferFacts(
    TransferIdentity identity,
    AssetDeployment deployment,
    ChainAddress source,
    ChainAddress destination,
    MinorUnits amount,
    long blockNumber,
    Instant occurredAt) {

  public TransferFacts {
    Objects.requireNonNull(identity);
    Objects.requireNonNull(deployment);
    Objects.requireNonNull(source);
    Objects.requireNonNull(destination);
    Objects.requireNonNull(amount);
    occurredAt = TimestampPrecision.canonical(occurredAt);
    if (!identity.networkCode().equals(deployment.networkCode())
        || !identity.networkCode().equals(source.networkCode())
        || !identity.networkCode().equals(destination.networkCode())) {
      throw new DomainRuleViolation("Transfer facts must belong to the same network");
    }
    if (blockNumber < 0) {
      throw new DomainRuleViolation("Inclusion block cannot be negative");
    }
  }

  public boolean matches(TransferFacts other) {
    return other != null
        && identity.equals(other.identity)
        && deployment.sameDenominationAs(other.deployment)
        && source.equals(other.source)
        && destination.equals(other.destination)
        && amount.equals(other.amount)
        && blockNumber == other.blockNumber
        && occurredAt.equals(other.occurredAt);
  }
}
