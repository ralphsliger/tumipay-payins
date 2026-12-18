package com.tumipay.model.custodyevent;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.transfer.OnChainTransfer;
import java.util.Objects;
import java.util.Optional;

public record EventFold(
    EventLease lease,
    CustodyEvent event,
    Optional<AssetDeployment> deployment,
    Optional<TransferGuard> guard,
    Optional<PayIn> owner,
    Optional<OnChainTransfer> projection) {

  public EventFold {
    Objects.requireNonNull(lease);
    Objects.requireNonNull(event);
    Objects.requireNonNull(deployment);
    Objects.requireNonNull(guard);
    Objects.requireNonNull(owner);
    Objects.requireNonNull(projection);
    if (projection.isPresent() && owner.isEmpty()) {
      throw new DomainRuleViolation("A transfer projection always has its original owner");
    }
  }
}
