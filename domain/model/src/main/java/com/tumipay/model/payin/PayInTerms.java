package com.tumipay.model.payin;

import com.tumipay.model.asset.SupportedAsset;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.time.TimestampPrecision;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record PayInTerms(
    UUID merchantId,
    String clientOrderId,
    SupportedAsset asset,
    MinorUnits expectedAmount,
    Instant createdAt,
    Instant expiresAt) {

  public PayInTerms {
    Objects.requireNonNull(merchantId);
    Objects.requireNonNull(asset);
    Objects.requireNonNull(expectedAmount);
    createdAt = TimestampPrecision.canonical(createdAt);
    expiresAt = TimestampPrecision.canonical(expiresAt);
    if (clientOrderId == null || clientOrderId.isBlank() || clientOrderId.length() > 128) {
      throw new DomainRuleViolation("Client order identifier must be present and bounded");
    }
    Duration lifetime = Duration.between(createdAt, expiresAt);
    if (lifetime.compareTo(Duration.ofMinutes(1)) < 0
        || lifetime.compareTo(Duration.ofDays(1)) > 0) {
      throw new DomainRuleViolation("Order lifetime must be between one minute and one day");
    }
    asset.deployment().requireAllowedAmount(expectedAmount);
  }
}
