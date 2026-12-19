package com.tumipay.scheduler;

import com.tumipay.usecase.expireunpaidpayins.ExpireUnpaidPayInsUseCase;
import com.tumipay.usecase.recoverdepositallocations.RecoverDepositAllocationsUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;

@RequiredArgsConstructor
public final class CreationRecoveryJob {

  private final RecoverDepositAllocationsUseCase recoverDepositAllocationsUseCase;
  private final ExpireUnpaidPayInsUseCase expireUnpaidPayInsUseCase;
  private final int batchSize;

  @Scheduled(
      initialDelayString = "${tumipay.pay-ins.recovery-interval}",
      fixedDelayString = "${tumipay.pay-ins.recovery-interval}")
  void recoverAllocations() {
    recoverDepositAllocationsUseCase.execute(batchSize);
  }

  @Scheduled(
      initialDelayString = "${tumipay.pay-ins.recovery-interval}",
      fixedDelayString = "${tumipay.pay-ins.recovery-interval}")
  void expireUnpaid() {
    expireUnpaidPayInsUseCase.execute(batchSize);
  }
}
