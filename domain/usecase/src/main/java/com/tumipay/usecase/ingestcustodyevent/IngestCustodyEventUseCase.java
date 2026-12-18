package com.tumipay.usecase.ingestcustodyevent;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.custodyevent.ReceivedCustodyEvent;
import com.tumipay.model.custodyevent.gateways.CustodyEventRepository;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.time.TimestampPrecision;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public final class IngestCustodyEventUseCase {

  private static final Duration MAX_FUTURE_SKEW = Duration.ofSeconds(60);

  private final CustodyEventRepository repository;
  private final AssetRegistry assets;
  private final Clock clock;
  private final String providerCode;

  public IngestCustodyEventUseCase(
      CustodyEventRepository repository, AssetRegistry assets, Clock clock, String providerCode) {
    this.repository = repository;
    this.assets = assets;
    this.clock = clock;
    this.providerCode = providerCode;
  }

  public CustodyReceipt ingest(CustodyEvent event, byte[] body) {
    Instant receivedAt = TimestampPrecision.canonical(clock.instant());
    if (event.eventAt().isAfter(receivedAt.plus(MAX_FUTURE_SKEW))) {
      throw new DomainRuleViolation("Observation time is too far in the future");
    }
    return repository.accept(
        new ReceivedCustodyEvent(providerCode, event, body, deploymentOf(event), receivedAt));
  }

  private Optional<AssetDeployment> deploymentOf(CustodyEvent event) {
    List<AssetDeployment> matches =
        assets.findActiveDeployments(event.identity().networkCode()).stream()
            .filter(event::isDescribedBy)
            .toList();
    return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
  }
}
