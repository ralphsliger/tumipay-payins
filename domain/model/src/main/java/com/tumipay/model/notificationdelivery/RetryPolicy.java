package com.tumipay.model.notificationdelivery;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public record RetryPolicy(int maximumAttempts, Duration base, Duration cap) {

  private static final Duration LONGEST_CAP = Duration.ofHours(1);

  public RetryPolicy {
    Objects.requireNonNull(base);
    Objects.requireNonNull(cap);
    if (maximumAttempts < 1 || maximumAttempts > 20) {
      throw new IllegalArgumentException("Delivery attempts must be between 1 and 20");
    }
    if (base.toMillis() < 1 || cap.compareTo(base) < 0 || cap.compareTo(LONGEST_CAP) > 0) {
      throw new IllegalArgumentException("Backoff base and cap must be positive and bounded");
    }
  }

  public DeliveryCompletion complete(
      NotificationDelivery delivery, DeliveryResult result, Instant finishedAt, double random) {
    DeliveryStatus status = statusAfter(delivery, result);
    Optional<Instant> next =
        status == DeliveryStatus.PENDING
            ? Optional.of(finishedAt.plus(delay(delivery.attempt(), random)))
            : Optional.empty();
    return new DeliveryCompletion(delivery, result, status, finishedAt, next);
  }

  public Duration delay(int attempt, double random) {
    if (attempt < 1 || random < 0 || random >= 1) {
      throw new IllegalArgumentException("Backoff needs a positive attempt and a unit random");
    }
    long ceiling = cap.toMillis();
    int doublings = attempt - 1;
    if (doublings < 62 && base.toMillis() <= (cap.toMillis() >> doublings)) {
      ceiling = base.toMillis() << doublings;
    }
    return Duration.ofMillis((long) Math.floor(random * ceiling));
  }

  private DeliveryStatus statusAfter(NotificationDelivery delivery, DeliveryResult result) {
    return switch (result.outcome()) {
      case DELIVERED -> DeliveryStatus.DELIVERED;
      case FAILED -> DeliveryStatus.FAILED;
      case RETRY ->
          delivery.attempt() >= maximumAttempts ? DeliveryStatus.EXHAUSTED : DeliveryStatus.PENDING;
    };
  }
}
