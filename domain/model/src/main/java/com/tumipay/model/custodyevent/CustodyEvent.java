package com.tumipay.model.custodyevent;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.time.TimestampPrecision;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public record CustodyEvent(
    String eventId,
    CustodyEventType type,
    TransferIdentity identity,
    ChainAddress source,
    ChainAddress destination,
    Optional<String> assetCode,
    Optional<ChainAddress> tokenContract,
    MinorUnits amount,
    long blockNumber,
    int confirmations,
    Instant occurredAt,
    Instant eventAt) {

  private static final int MAX_EVENT_ID_LENGTH = 128;

  public CustodyEvent {
    if (eventId == null || eventId.isBlank() || eventId.length() > MAX_EVENT_ID_LENGTH) {
      throw new DomainRuleViolation("Provider event identifier must be present and bounded");
    }
    Objects.requireNonNull(type);
    Objects.requireNonNull(identity);
    Objects.requireNonNull(amount);
    requireSameNetwork(identity, source);
    requireSameNetwork(identity, destination);
    Objects.requireNonNull(assetCode);
    Objects.requireNonNull(tokenContract);
    tokenContract.ifPresent(token -> requireSameNetwork(identity, token));
    if (assetCode.isEmpty() && tokenContract.isEmpty()) {
      throw new DomainRuleViolation("Observation requires an asset code or token contract");
    }
    if (blockNumber < 0 || confirmations < 0) {
      throw new DomainRuleViolation("Inclusion block and confirmations cannot be negative");
    }
    occurredAt = TimestampPrecision.canonical(occurredAt);
    eventAt = TimestampPrecision.canonical(eventAt);
    if (occurredAt.isAfter(eventAt)) {
      throw new DomainRuleViolation("Transfer cannot occur after its observation");
    }
  }

  public boolean isReorganization() {
    return type == CustodyEventType.TRANSFER_REORGED;
  }

  public boolean isDescribedBy(AssetDeployment deployment) {
    return deployment.networkCode().equals(identity.networkCode())
        && assetCode.map(deployment.assetCode()::equals).orElse(true)
        && tokenContract
            .map(token -> token.value().equals(deployment.tokenIdentifier()))
            .orElse(true);
  }

  public TransferFacts factsFor(AssetDeployment deployment) {
    if (!isDescribedBy(deployment)) {
      throw new DomainRuleViolation("Observation does not describe this deployment");
    }
    return new TransferFacts(
        identity, deployment, source, destination, amount, blockNumber, occurredAt);
  }

  private static void requireSameNetwork(TransferIdentity identity, ChainAddress address) {
    if (!Objects.requireNonNull(address).networkCode().equals(identity.networkCode())) {
      throw new DomainRuleViolation("Observation addresses must belong to the transfer network");
    }
  }
}
