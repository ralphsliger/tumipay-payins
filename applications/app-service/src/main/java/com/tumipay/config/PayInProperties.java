package com.tumipay.config;

import com.tumipay.custody.adapter.DeterministicCustodyProvider;
import java.time.Duration;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("tumipay.pay-ins")
public record PayInProperties(
    int defaultExpirationMinutes,
    Set<String> webhookAllowedHosts,
    DeterministicCustodyProvider.Mode custodyMode,
    int recoveryBatchSize,
    int allocationAttempts,
    Duration allocationLease) {

  public PayInProperties {
    if (webhookAllowedHosts == null || webhookAllowedHosts.isEmpty()) {
      throw new IllegalArgumentException("At least one webhook host must be allowlisted");
    }
    if (custodyMode == null || allocationLease == null) {
      throw new IllegalArgumentException("Custody mode and allocation lease are required");
    }
    if (recoveryBatchSize < 1 || recoveryBatchSize > 20) {
      throw new IllegalArgumentException("Recovery batch must be between 1 and 20");
    }
    webhookAllowedHosts = Set.copyOf(webhookAllowedHosts);
  }
}
