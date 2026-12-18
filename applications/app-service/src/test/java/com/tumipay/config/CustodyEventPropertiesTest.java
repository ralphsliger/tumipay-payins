package com.tumipay.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class CustodyEventPropertiesTest {

  private static final String SECRET = "synthetic-custody-webhook-secret-0001";

  @Test
  void neverRendersTheWebhookSecret() {
    CustodyEventProperties properties =
        new CustodyEventProperties("SIMULATED_CUSTODY", SECRET, 20, 8, Duration.ofSeconds(30));

    assertThat(properties.toString()).doesNotContain(SECRET).contains("<redacted>");
    assertThat(properties.webhookSecretBytes()).hasSize(SECRET.length());
  }

  @Test
  void rejectsShortSecretsAndUnboundedWork() {
    assertThatThrownBy(
            () ->
                new CustodyEventProperties(
                    "SIMULATED_CUSTODY", "short", 20, 8, Duration.ofSeconds(30)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new CustodyEventProperties(
                    "SIMULATED_CUSTODY", SECRET, 101, 8, Duration.ofSeconds(30)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new CustodyEventProperties("SIMULATED_CUSTODY", SECRET, 20, 8, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
