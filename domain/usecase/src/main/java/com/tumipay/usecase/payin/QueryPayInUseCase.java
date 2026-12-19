package com.tumipay.usecase.payin;

import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.payin.gateways.PayInReadStore;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.PayInDetails;
import com.tumipay.model.payin.query.TransferPage;
import java.util.Optional;
import java.util.UUID;

public final class QueryPayInUseCase {

  private final PayInReadStore store;

  public QueryPayInUseCase(PayInReadStore store) {
    this.store = store;
  }

  public PayInDetails detail(UUID payInId) {
    return store.detail(payInId);
  }

  public HistoryPage history(UUID payInId, int limit, Optional<HistoryPage.Cursor> cursor) {
    requireLimit(limit);
    cursor.ifPresent(
        position -> {
          if (!position.payInId().equals(payInId) || position.sequence() < 1) {
            throw ApplicationProblem.invalid("cursor");
          }
        });
    return store.history(payInId, limit, cursor);
  }

  public TransferPage transfers(UUID payInId, int limit, Optional<TransferPage.Cursor> cursor) {
    requireLimit(limit);
    cursor.ifPresent(
        position -> {
          if (!position.payInId().equals(payInId)) {
            throw ApplicationProblem.invalid("cursor");
          }
        });
    return store.transfers(payInId, limit, cursor);
  }

  private static void requireLimit(int limit) {
    if (limit < 1 || limit > 100) {
      throw ApplicationProblem.invalid("limit");
    }
  }
}
