package com.tumipay.model.notificationdelivery;

import com.tumipay.model.exception.DomainRuleViolation;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public record DeliveryCompletion(
    NotificationDelivery delivery,
    DeliveryResult result,
    DeliveryStatus status,
    Instant finishedAt,
    Optional<Instant> nextAttemptAt) {

  public DeliveryCompletion {
    Objects.requireNonNull(delivery);
    Objects.requireNonNull(result);
    Objects.requireNonNull(status);
    Objects.requireNonNull(finishedAt);
    Objects.requireNonNull(nextAttemptAt);
    if ((status == DeliveryStatus.PENDING) != nextAttemptAt.isPresent()) {
      throw new DomainRuleViolation("Only a retry schedules a next attempt");
    }
  }
}
