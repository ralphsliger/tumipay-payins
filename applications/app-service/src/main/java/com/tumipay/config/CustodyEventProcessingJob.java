package com.tumipay.config;

import com.tumipay.usecase.processcustodyevents.ProcessCustodyEventsUseCase;
import org.springframework.scheduling.annotation.Scheduled;

final class CustodyEventProcessingJob {

  private final ProcessCustodyEventsUseCase processing;

  CustodyEventProcessingJob(ProcessCustodyEventsUseCase processing) {
    this.processing = processing;
  }

  @Scheduled(
      initialDelayString = "${tumipay.custody-events.processing-interval}",
      fixedDelayString = "${tumipay.custody-events.processing-interval}")
  void run() {
    processing.processDue();
  }
}
