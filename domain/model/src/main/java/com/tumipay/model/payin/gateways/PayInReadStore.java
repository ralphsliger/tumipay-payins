package com.tumipay.model.payin.gateways;

import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.PayInDetails;
import com.tumipay.model.payin.query.TransferPage;
import java.util.Optional;
import java.util.UUID;

public interface PayInReadStore {

  PayInDetails detail(UUID payInId);

  HistoryPage history(UUID payInId, int limit, Optional<HistoryPage.Cursor> cursor);

  TransferPage transfers(UUID payInId, int limit, Optional<TransferPage.Cursor> cursor);
}
