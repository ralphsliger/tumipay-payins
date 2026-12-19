package com.tumipay.usecase.expireunpaidpayins;

import com.tumipay.model.creation.gateways.CreationStore;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class ExpireUnpaidPayInsUseCase {

  private static final int MAXIMUM_BATCH = 20;

  private final CreationStore creationStore;
  private final Clock clock;

  public void execute(int limit) {
    if (limit < 1 || limit > MAXIMUM_BATCH) {
      throw new IllegalArgumentException("Expiration batch must contain between 1 and 20 orders");
    }
    for (UUID payInId : creationStore.findExpiredUnpaid(limit)) {
      creationStore.expireUnpaid(payInId, payIn -> payIn.expire(clock.instant()));
    }
  }
}
