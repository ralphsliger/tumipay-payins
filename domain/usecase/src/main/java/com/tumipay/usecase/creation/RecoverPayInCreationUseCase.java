package com.tumipay.usecase.creation;

import com.tumipay.model.creation.gateways.CreationStore;
import java.time.Clock;
import java.util.UUID;

public final class RecoverPayInCreationUseCase {

  private final CreationStore store;
  private final AllocateDepositAddressUseCase allocation;
  private final Clock clock;

  public RecoverPayInCreationUseCase(
      CreationStore store, AllocateDepositAddressUseCase allocation, Clock clock) {
    this.store = store;
    this.allocation = allocation;
    this.clock = clock;
  }

  public void recoverAllocations(int limit) {
    requireBatchLimit(limit);
    for (UUID payInId : store.findDueAllocations(limit)) {
      allocation.execute(payInId);
    }
  }

  public void expireUnpaid(int limit) {
    requireBatchLimit(limit);
    for (UUID payInId : store.findExpiredUnpaid(limit)) {
      store.expireUnpaid(payInId, payIn -> payIn.expire(clock.instant()));
    }
  }

  private static void requireBatchLimit(int limit) {
    if (limit < 1 || limit > 20) {
      throw new IllegalArgumentException("Recovery batch must contain between 1 and 20 orders");
    }
  }
}
