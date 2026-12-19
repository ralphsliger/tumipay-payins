package com.tumipay.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NotificationPropertiesTest {

  private static final String KEY = "synthetic-merchant-signing-key-0123456789";
  private static final URI RECEIVER = URI.create("http://merchant-receiver:8090/notifications");

  @Test
  void neverRendersSigningKeysAndKeepsPublicEgressWithoutReceiver() {
    NotificationProperties properties = properties(NotificationProperties.EgressMode.PUBLIC, null);

    assertThat(properties.toString()).doesNotContain(KEY).contains("<redacted>");
    assertThat(properties.simulationReceiver()).isEmpty();
    assertThat(properties.signingKeyBytes().get("MERCHANT")).hasSize(KEY.length());
  }

  @Test
  void simulationEgressTargetsOnlyItsFixedReceiver() {
    NotificationProperties properties =
        properties(NotificationProperties.EgressMode.SIMULATION, RECEIVER);

    assertThat(properties.simulationReceiver()).contains(RECEIVER);
  }

  @Test
  void rejectsMissingKeysOrMismatchedEgress() {
    assertThatThrownBy(() -> withKeys(Map.of())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> withKeys(Map.of("MERCHANT", "short")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> properties(NotificationProperties.EgressMode.SIMULATION, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> properties(NotificationProperties.EgressMode.PUBLIC, RECEIVER))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void leaseMustOutliveConnectAndReadTimeouts() {
    assertThatThrownBy(
            () ->
                new NotificationProperties(
                    NotificationProperties.EgressMode.PUBLIC,
                    null,
                    Map.of("MERCHANT", KEY),
                    20,
                    8,
                    Duration.ofSeconds(1),
                    Duration.ofSeconds(300),
                    Duration.ofSeconds(10),
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(5)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static NotificationProperties properties(
      NotificationProperties.EgressMode mode, URI receiver) {
    return new NotificationProperties(
        mode,
        receiver,
        Map.of("MERCHANT", KEY),
        20,
        8,
        Duration.ofSeconds(1),
        Duration.ofSeconds(300),
        Duration.ofSeconds(30),
        Duration.ofSeconds(2),
        Duration.ofSeconds(5));
  }

  private static NotificationProperties withKeys(Map<String, String> keys) {
    return new NotificationProperties(
        NotificationProperties.EgressMode.PUBLIC,
        null,
        keys,
        20,
        8,
        Duration.ofSeconds(1),
        Duration.ofSeconds(300),
        Duration.ofSeconds(30),
        Duration.ofSeconds(2),
        Duration.ofSeconds(5));
  }
}
