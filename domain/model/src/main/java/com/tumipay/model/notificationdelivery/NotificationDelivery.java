package com.tumipay.model.notificationdelivery;

import com.tumipay.model.exception.DomainRuleViolation;
import java.net.URI;
import java.util.Objects;
import java.util.UUID;

public record NotificationDelivery(
    UUID notificationId,
    UUID payInId,
    long sequence,
    URI destination,
    String signingKeyReference,
    byte[] payload,
    int attempt,
    long leaseToken) {

  public static final int MAX_PAYLOAD_BYTES = 32768;

  public NotificationDelivery {
    Objects.requireNonNull(notificationId);
    Objects.requireNonNull(payInId);
    Objects.requireNonNull(destination);
    Objects.requireNonNull(signingKeyReference);
    if (sequence < 1 || attempt < 1 || leaseToken < 1) {
      throw new DomainRuleViolation("Delivery sequence, attempt and token must be positive");
    }
    if (payload == null || payload.length == 0 || payload.length > MAX_PAYLOAD_BYTES) {
      throw new DomainRuleViolation("Notification payload must be present and bounded");
    }
    payload = payload.clone();
  }

  @Override
  public byte[] payload() {
    return payload.clone();
  }
}
