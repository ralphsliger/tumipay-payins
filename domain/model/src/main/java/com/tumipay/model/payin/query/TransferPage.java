package com.tumipay.model.payin.query;

import com.tumipay.model.transfer.OnChainTransfer;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public record TransferPage(List<Item> items, Optional<Cursor> nextCursor) {

  public TransferPage {
    items = List.copyOf(items);
  }

  public record Item(UUID transferId, OnChainTransfer transfer, Instant recordedAt) {}

  public record Cursor(UUID payInId, Instant recordedAt, UUID transferId) {}
}
