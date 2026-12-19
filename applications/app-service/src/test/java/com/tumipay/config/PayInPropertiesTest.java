package com.tumipay.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.tumipay.custody.adapter.DeterministicCustodyProvider.Mode;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PayInPropertiesTest {

  private static final Duration LEASE = Duration.ofSeconds(30);

  @Test
  void keepsAnImmutableCopyOfTheOperatorAllowlist() {
    Set<String> hosts = new HashSet<>(Set.of("merchant.example"));
    PayInProperties properties = new PayInProperties(30, hosts, Mode.SUCCESS, 20, 8, LEASE);

    hosts.add("other.example");

    assertThat(properties.webhookAllowedHosts()).containsExactly("merchant.example");
  }

  @Test
  void rejectsMissingAllowlistAndUnboundedRecoveryBatches() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PayInProperties(30, Set.of(), Mode.SUCCESS, 20, 8, LEASE));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () -> new PayInProperties(30, Set.of("merchant.example"), Mode.SUCCESS, 21, 8, LEASE));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PayInProperties(30, Set.of("merchant.example"), null, 20, 8, LEASE));
  }
}
