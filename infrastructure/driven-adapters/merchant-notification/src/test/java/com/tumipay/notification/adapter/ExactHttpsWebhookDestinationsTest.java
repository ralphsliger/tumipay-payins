package com.tumipay.notification.adapter;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.ApplicationProblem;
import java.net.URI;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ExactHttpsWebhookDestinationsTest {

  @Test
  void allowsOnlyExactConfiguredHttpsPublicHostAnd443() {
    ExactHttpsWebhookDestinations policy =
        new ExactHttpsWebhookDestinations(Set.of("merchant.example.com"));
    policy.requireAllowed(URI.create("https://merchant.example.com/events?synthetic=true"));
    policy.requireAllowed(URI.create("https://MERCHANT.EXAMPLE.COM:443/events"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://merchant.example.com/events",
        "https://other.example.com/events",
        "https://merchant.example.com.attacker.com",
        "https://user@merchant.example.com/events",
        "https://merchant.example.com/events#fragment",
        "https://merchant.example.com:444/events",
        "https://localhost/events",
        "https://127.0.0.1/events",
        "https://[::1]/events",
        "https://merchant.example.com./events",
        "https://sub.merchant.example.com/events",
        "https://merchant.example.com@127.0.0.1/events"
      })
  void rejectsUnsafeOrNonExactDestinations(String destination) {
    ExactHttpsWebhookDestinations policy =
        new ExactHttpsWebhookDestinations(Set.of("merchant.example.com"));
    assertThatThrownBy(() -> policy.requireAllowed(URI.create(destination)))
        .isInstanceOf(ApplicationProblem.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "localhost",
        "127.0.0.1",
        "[::1]",
        "*.example.com",
        "a.localhost",
        "example.com.",
        "https://example.com"
      })
  void rejectsUnsafeOperatorHostConfiguration(String host) {
    assertThatThrownBy(() -> new ExactHttpsWebhookDestinations(Set.of(host)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
