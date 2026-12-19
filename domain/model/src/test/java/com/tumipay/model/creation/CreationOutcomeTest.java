package com.tumipay.model.creation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CreationOutcomeTest {

  private static final UUID PAY_IN = UUID.fromString("22222222-2222-4222-8222-222222222222");

  @ParameterizedTest
  @EnumSource(
      value = CreationOutcome.Status.class,
      names = {"ALLOCATED", "PERMANENT_FAILURE"})
  void allocationAndPermanentFailureAreCompletedWithAStoredReply(CreationOutcome.Status status) {
    assertThat(new CreationOutcome(PAY_IN, status, 0).isCompleted()).isTrue();
  }

  @ParameterizedTest
  @EnumSource(
      value = CreationOutcome.Status.class,
      names = {"BUSY", "RETRYABLE", "RETRY_EXHAUSTED"})
  void busyAndRetryableCreationsAreStillPending(CreationOutcome.Status status) {
    assertThat(new CreationOutcome(PAY_IN, status, 5).isCompleted()).isFalse();
  }
}
