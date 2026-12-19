package com.tumipay.scheduler;

import com.tumipay.usecase.processcustodyevents.ProcessCustodyEventsUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;

@RequiredArgsConstructor
public final class CustodyEventProcessingJob {

  private final ProcessCustodyEventsUseCase processCustodyEventsUseCase;

  @Scheduled(
      initialDelayString = "${tumipay.custody-events.processing-interval}",
      fixedDelayString = "${tumipay.custody-events.processing-interval}")
  void run() {
    processCustodyEventsUseCase.processDue();
  }
}
