package com.tumipay.model.notificationdelivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RetryPolicyTest {

  private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
  private static final RetryPolicy POLICY =
      new RetryPolicy(8, Duration.ofSeconds(1), Duration.ofSeconds(300));

  @ParameterizedTest
  @CsvSource({
    "1, 0.5, 500",
    "2, 0.5, 1000",
    "4, 0.999, 7992",
    "9, 0.5, 128000",
    "10, 0.5, 150000",
    "40, 0.5, 150000",
    "100, 0.0, 0"
  })
  void fullJitterDrawsUniformlyBelowTheCappedExponentialCeiling(
      int attempt, double random, long millis) {
    assertThat(POLICY.delay(attempt, random)).isEqualTo(Duration.ofMillis(millis));
  }

  @Test
  void retryBeforeTheLimitSchedulesTheNextAttempt() {
    DeliveryCompletion completion =
        POLICY.complete(delivery(3), DeliveryResult.ofStatus(503), NOW, 0.5);

    assertThat(completion.status()).isEqualTo(DeliveryStatus.PENDING);
    assertThat(completion.nextAttemptAt()).contains(NOW.plusSeconds(2));
  }

  @Test
  void retryAtTheLimitExhaustsWithoutAnotherAttempt() {
    DeliveryCompletion completion =
        POLICY.complete(delivery(8), DeliveryResult.transportFailure(), NOW, 0.5);

    assertThat(completion.status()).isEqualTo(DeliveryStatus.EXHAUSTED);
    assertThat(completion.nextAttemptAt()).isEmpty();
  }

  @Test
  void successAndPermanentFailureAreFinalOnAnyAttempt() {
    assertThat(POLICY.complete(delivery(1), DeliveryResult.ofStatus(204), NOW, 0.5).status())
        .isEqualTo(DeliveryStatus.DELIVERED);
    assertThat(POLICY.complete(delivery(1), DeliveryResult.ofStatus(400), NOW, 0.5).status())
        .isEqualTo(DeliveryStatus.FAILED);
  }

  @Test
  void rejectsUnboundedOrInvertedConfiguration() {
    assertThatThrownBy(() -> new RetryPolicy(0, Duration.ofSeconds(1), Duration.ofSeconds(2)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RetryPolicy(8, Duration.ofSeconds(5), Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RetryPolicy(8, Duration.ofSeconds(1), Duration.ofHours(2)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> POLICY.delay(1, 1.0)).isInstanceOf(IllegalArgumentException.class);
  }

  static NotificationDelivery delivery(int attempt) {
    return new NotificationDelivery(
        UUID.fromString("55555555-5555-4555-8555-555555555555"),
        UUID.fromString("22222222-2222-4222-8222-222222222222"),
        5,
        URI.create("https://merchant.example.com/tumipay/events"),
        "TUMIPAY_MERCHANT_DEMO_WEBHOOK_SECRET",
        "{\"sequence\":5}".getBytes(StandardCharsets.UTF_8),
        attempt,
        attempt);
  }
}
