package com.tumipay.model.custodyevent;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.SettlementAccounts;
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
    Optional<OnChainTransfer> projection,
    Optional<SettlementAccounts> accounts,
    Optional<JournalEntry> settlement,
    boolean otherObservationsUnresolved) {

  public EventFold {
    Objects.requireNonNull(lease);
    Objects.requireNonNull(event);
    Objects.requireNonNull(deployment);
    Objects.requireNonNull(guard);
    Objects.requireNonNull(owner);
    Objects.requireNonNull(projection);
    Objects.requireNonNull(accounts);
    Objects.requireNonNull(settlement);
    if (owner.isEmpty()
        && (projection.isPresent() || accounts.isPresent() || settlement.isPresent())) {
      throw new DomainRuleViolation("Projection and accounting context require the order owner");
    }
  }
}
