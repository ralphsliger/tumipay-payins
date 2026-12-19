package com.tumipay.model.ledger.gateways;

import com.tumipay.model.ledger.BalanceByPrecision;
import java.util.List;
import java.util.UUID;

public interface JournalQuery {

  List<BalanceByPrecision> findLiabilityNets(UUID merchantId, String assetCode);
}
