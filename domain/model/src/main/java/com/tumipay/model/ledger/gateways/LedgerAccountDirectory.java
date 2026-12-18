package com.tumipay.model.ledger.gateways;

import com.tumipay.model.ledger.LedgerAccount;
import java.util.Optional;
import java.util.UUID;

public interface LedgerAccountDirectory {

  Optional<LedgerAccount> findCustodyAccount(UUID deploymentId);

  Optional<LedgerAccount> findMerchantLiabilityAccount(UUID merchantId, UUID deploymentId);
}
