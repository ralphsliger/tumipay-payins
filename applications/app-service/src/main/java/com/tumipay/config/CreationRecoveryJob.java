package com.tumipay.config;

import com.tumipay.usecase.creation.RecoverPayInCreationUseCase;
import org.springframework.scheduling.annotation.Scheduled;

final class CreationRecoveryJob {

  private final RecoverPayInCreationUseCase recovery;
  private final int batchSize;

  CreationRecoveryJob(RecoverPayInCreationUseCase recovery, int batchSize) {
    this.recovery = recovery;
    this.batchSize = batchSize;
  }

  @Scheduled(
      initialDelayString = "${tumipay.pay-ins.recovery-interval}",
      fixedDelayString = "${tumipay.pay-ins.recovery-interval}")
  void recoverAllocations() {
    recovery.recoverAllocations(batchSize);
  }

  @Scheduled(
      initialDelayString = "${tumipay.pay-ins.recovery-interval}",
      fixedDelayString = "${tumipay.pay-ins.recovery-interval}")
  void expireUnpaid() {
    recovery.expireUnpaid(batchSize);
  }
}
