package com.tumipay.model.ledger.gateways;

import com.tumipay.model.ledger.BalanceByPrecision;
import com.tumipay.model.ledger.JournalEntry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JournalQuery {

  Optional<JournalEntry> findEntry(UUID entryId);

  List<BalanceByPrecision> findLiabilityNets(UUID merchantId, String assetCode);
}
