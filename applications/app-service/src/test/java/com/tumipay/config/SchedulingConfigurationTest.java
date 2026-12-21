package com.tumipay.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.QueryTimeoutException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

class SchedulingConfigurationTest {

  @Test
  void workerScheduleKeepsRunningAfterATransientFailure() throws InterruptedException {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    new SchedulingConfiguration().workerFailureHandling().customize(scheduler);
    scheduler.initialize();
    AtomicInteger cycles = new AtomicInteger();
    CountDownLatch recovered = new CountDownLatch(1);
    try {
      scheduler.scheduleWithFixedDelay(
          () -> {
            if (cycles.incrementAndGet() == 1) {
              throw new QueryTimeoutException("canceling statement due to user request");
            }
            recovered.countDown();
          },
          Duration.ofMillis(10));

      assertThat(recovered.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(cycles.get()).isGreaterThanOrEqualTo(2);
    } finally {
      scheduler.shutdown();
    }
  }
}
