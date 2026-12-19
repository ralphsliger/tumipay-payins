package com.tumipay.model.notificationdelivery;

import com.tumipay.model.exception.DomainRuleViolation;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

public record DeliveryResult(
    DeliveryOutcome outcome, OptionalInt statusCode, Optional<FailureCategory> failure) {

  public DeliveryResult {
    Objects.requireNonNull(outcome);
    Objects.requireNonNull(statusCode);
    Objects.requireNonNull(failure);
    if ((outcome == DeliveryOutcome.DELIVERED) != failure.isEmpty()) {
      throw new DomainRuleViolation("Only an undelivered result has a failure category");
    }
    if (statusCode.isPresent() && (statusCode.getAsInt() < 100 || statusCode.getAsInt() > 599)) {
      throw new DomainRuleViolation("Status code must be a valid response status");
    }
  }

  public static DeliveryResult ofStatus(int status) {
    OptionalInt code = OptionalInt.of(status);
    if (status >= 200 && status < 300) {
      return new DeliveryResult(DeliveryOutcome.DELIVERED, code, Optional.empty());
    }
    if (status >= 300 && status < 400) {
      return new DeliveryResult(
          DeliveryOutcome.FAILED, code, Optional.of(FailureCategory.REDIRECT));
    }
    DeliveryOutcome outcome = isRetryable(status) ? DeliveryOutcome.RETRY : DeliveryOutcome.FAILED;
    return new DeliveryResult(outcome, code, Optional.of(FailureCategory.REJECTED_STATUS));
  }

  public static DeliveryResult transportFailure() {
    return new DeliveryResult(
        DeliveryOutcome.RETRY, OptionalInt.empty(), Optional.of(FailureCategory.TRANSPORT));
  }

  public static DeliveryResult rejected(FailureCategory category) {
    return new DeliveryResult(DeliveryOutcome.FAILED, OptionalInt.empty(), Optional.of(category));
  }

  private static boolean isRetryable(int status) {
    return status == 408 || status == 425 || status == 429 || status >= 500;
  }
}
