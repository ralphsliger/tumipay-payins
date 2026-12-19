package com.tumipay.model.notificationdelivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.LongUnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RetryPolicyTest {

  private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
  private static final RetryPolicy POLICY =
      new RetryPolicy(8, Duration.ofSeconds(1), Duration.ofSeconds(300));
  private static final LongUnaryOperator HALF = bound -> bound / 2;

  @ParameterizedTest
  @CsvSource({
    "1, 1000",
    "2, 2000",
    "4, 8000",
    "9, 256000",
    "10, 300000",
    "40, 300000",
    "100, 300000"
  })
  void jitterIsDrawnBelowTheCappedExponentialCeiling(int attempt, long ceiling) {
    assertThat(POLICY.delay(attempt, bound -> bound - 1)).isEqualTo(Duration.ofMillis(ceiling - 1));
    assertThat(POLICY.delay(attempt, bound -> 0)).isZero();
  }

  @Test
  void retryBeforeTheLimitSchedulesTheNextAttempt() {
    DeliveryCompletion completion =
        POLICY.complete(delivery(3), DeliveryResult.ofStatus(503), NOW, HALF);

    assertThat(completion.status()).isEqualTo(DeliveryStatus.PENDING);
    assertThat(completion.nextAttemptAt()).contains(NOW.plusSeconds(2));
  }

  @Test
  void retryAtTheLimitExhaustsWithoutAnotherAttempt() {
    DeliveryCompletion completion =
        POLICY.complete(delivery(8), DeliveryResult.transportFailure(), NOW, HALF);

    assertThat(completion.status()).isEqualTo(DeliveryStatus.EXHAUSTED);
    assertThat(completion.nextAttemptAt()).isEmpty();
  }

  @Test
  void successAndPermanentFailureAreFinalOnAnyAttempt() {
    assertThat(POLICY.complete(delivery(1), DeliveryResult.ofStatus(204), NOW, HALF).status())
        .isEqualTo(DeliveryStatus.DELIVERED);
    assertThat(POLICY.complete(delivery(1), DeliveryResult.ofStatus(400), NOW, HALF).status())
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
    assertThatThrownBy(() -> POLICY.delay(1, bound -> bound))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> POLICY.delay(0, HALF)).isInstanceOf(IllegalArgumentException.class);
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
