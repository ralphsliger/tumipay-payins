package com.tumipay.model.payin.query;

import com.tumipay.model.payin.PayInTransition;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public record HistoryPage(List<PayInTransition> items, Optional<Cursor> nextCursor) {

  public HistoryPage {
    items = List.copyOf(items);
  }

  public record Cursor(UUID payInId, long sequence) {}
}
