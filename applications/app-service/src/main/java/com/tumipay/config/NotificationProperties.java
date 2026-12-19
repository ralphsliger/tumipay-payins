package com.tumipay.config;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("tumipay.notifications")
public record NotificationProperties(
    EgressMode egressMode,
    URI simulationReceiverUrl,
    Map<String, String> signingKeys,
    int batchSize,
    int attempts,
    Duration backoffBase,
    Duration backoffCap,
    Duration lease,
    Duration connectTimeout,
    Duration readTimeout) {

  private static final int MINIMUM_KEY_BYTES = 32;
  private static final Duration LEASE_MARGIN = Duration.ofSeconds(5);

  public enum EgressMode {
    PUBLIC,
    SIMULATION
  }

  public NotificationProperties {
    requireKeys(signingKeys);
    requireEgress(egressMode, simulationReceiverUrl);
    if (batchSize < 1 || batchSize > 100 || attempts < 1 || attempts > 20) {
      throw new IllegalArgumentException("Notification batch and attempts must be bounded");
    }
    requirePositive(connectTimeout, Duration.ofSeconds(10));
    requirePositive(readTimeout, Duration.ofSeconds(30));
    if (lease == null || lease.compareTo(connectTimeout.plus(readTimeout).plus(LEASE_MARGIN)) < 0) {
      throw new IllegalArgumentException("Notification lease must exceed both timeouts by 5s");
    }
    signingKeys = Map.copyOf(signingKeys);
  }

  public Map<String, byte[]> signingKeyBytes() {
    Map<String, byte[]> keys = new HashMap<>();
    for (Map.Entry<String, String> key : signingKeys.entrySet()) {
      keys.put(key.getKey(), key.getValue().getBytes(StandardCharsets.UTF_8));
    }
    return keys;
  }

  public Optional<URI> simulationReceiver() {
    return egressMode == EgressMode.SIMULATION
        ? Optional.of(simulationReceiverUrl)
        : Optional.empty();
  }

  @Override
  public String toString() {
    return "NotificationProperties[egressMode="
        + egressMode
        + ", signingKeys="
        + signingKeys.keySet()
        + " <redacted>]";
  }

  private static void requireKeys(Map<String, String> keys) {
    if (keys == null || keys.isEmpty()) {
      throw new IllegalArgumentException("At least one merchant signing key is required");
    }
    for (String value : keys.values()) {
      if (value == null || value.getBytes(StandardCharsets.UTF_8).length < MINIMUM_KEY_BYTES) {
        throw new IllegalArgumentException("Merchant signing keys must contain at least 32 bytes");
      }
    }
  }

  private static void requireEgress(EgressMode mode, URI receiver) {
    if (mode == null) {
      throw new IllegalArgumentException("Notification egress mode is required");
    }
    if (mode == EgressMode.SIMULATION
        && (receiver == null || receiver.getHost() == null || receiver.getRawUserInfo() != null)) {
      throw new IllegalArgumentException("Simulation egress requires one fixed receiver URL");
    }
    if (mode == EgressMode.PUBLIC && receiver != null) {
      throw new IllegalArgumentException("Public egress must not configure a simulation receiver");
    }
  }

  private static void requirePositive(Duration value, Duration maximum) {
    if (value == null || value.isNegative() || value.isZero() || value.compareTo(maximum) > 0) {
      throw new IllegalArgumentException("Notification timeouts must be positive and bounded");
    }
  }
}
