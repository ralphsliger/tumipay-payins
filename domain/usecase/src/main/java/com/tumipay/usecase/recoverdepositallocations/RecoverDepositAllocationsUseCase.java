package com.tumipay.usecase.recoverdepositallocations;

import com.tumipay.model.creation.gateways.CreationStore;
import com.tumipay.usecase.allocatedepositaddress.AllocateDepositAddressUseCase;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class RecoverDepositAllocationsUseCase {

  private static final int MAXIMUM_BATCH = 20;

  private final CreationStore creationStore;
  private final AllocateDepositAddressUseCase allocateDepositAddressUseCase;

  public void execute(int limit) {
    if (limit < 1 || limit > MAXIMUM_BATCH) {
      throw new IllegalArgumentException("Recovery batch must contain between 1 and 20 orders");
    }
    for (UUID payInId : creationStore.findDueAllocations(limit)) {
      allocateDepositAddressUseCase.execute(payInId);
    }
  }
}
