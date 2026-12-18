package com.tumipay.config;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("tumipay.custody-events")
public record CustodyEventProperties(
    String providerCode, String webhookSecret, int batchSize, int attempts, Duration lease) {

  private static final int MINIMUM_SECRET_BYTES = 32;

  public CustodyEventProperties {
    if (webhookSecret == null
        || webhookSecret.getBytes(StandardCharsets.UTF_8).length < MINIMUM_SECRET_BYTES) {
      throw new IllegalArgumentException("Custody webhook secret must contain at least 32 bytes");
    }
    if (batchSize < 1 || batchSize > 100 || attempts < 1 || attempts > 20) {
      throw new IllegalArgumentException("Custody event batch and attempts must be bounded");
    }
    if (lease == null || lease.isNegative() || lease.isZero()) {
      throw new IllegalArgumentException("Custody event lease must be positive");
    }
  }

  public byte[] webhookSecretBytes() {
    return webhookSecret.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  public String toString() {
    return "CustodyEventProperties[providerCode=" + providerCode + ", webhookSecret=<redacted>]";
  }
}
