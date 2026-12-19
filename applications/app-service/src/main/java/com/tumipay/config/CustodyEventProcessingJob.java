package com.tumipay.config;

import com.tumipay.usecase.processcustodyevents.ProcessCustodyEventsUseCase;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class CustodyEventProcessingJob {

  private final ProcessCustodyEventsUseCase processing;

  @Scheduled(
      initialDelayString = "${tumipay.custody-events.processing-interval}",
      fixedDelayString = "${tumipay.custody-events.processing-interval}")
  void run() {
    processing.processDue();
  }
}
