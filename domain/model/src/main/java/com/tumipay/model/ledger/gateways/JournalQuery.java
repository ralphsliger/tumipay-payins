package com.tumipay.model.ledger.gateways;

import com.tumipay.model.ledger.DenominatedBalance;
import com.tumipay.model.ledger.JournalEntry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JournalQuery {

  Optional<JournalEntry> findEntry(UUID entryId);

  List<DenominatedBalance> findLiabilityNets(UUID merchantId, String assetCode);
}
