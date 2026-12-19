package com.tumipay.model.notificationdelivery;

import com.tumipay.model.exception.DomainRuleViolation;
import java.util.Objects;
import java.util.UUID;

public record StoppedNotification(UUID notificationId, UUID payInId, DeliveryStatus status) {

  public StoppedNotification {
    Objects.requireNonNull(notificationId);
    Objects.requireNonNull(payInId);
    if (status == null || !status.stopsDelivery()) {
      throw new DomainRuleViolation("Only failed or exhausted deliveries are stopped");
    }
  }
}
