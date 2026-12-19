package com.tumipay.config;

import com.tumipay.usecase.creation.RecoverPayInCreationUseCase;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class CreationRecoveryJob {

  private final RecoverPayInCreationUseCase recovery;
  private final int batchSize;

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
