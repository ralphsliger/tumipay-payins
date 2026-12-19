package com.tumipay.notification.adapter;

import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.merchant.gateways.WebhookDestinations;
import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public final class ExactHttpsWebhookDestinations implements WebhookDestinations {
  private final Set<String> hosts;

  public ExactHttpsWebhookDestinations(Set<String> hosts) {
    this.hosts =
        hosts.stream()
            .map(ExactHttpsWebhookDestinations::safeHost)
            .collect(Collectors.toUnmodifiableSet());
  }

  @Override
  public void requireAllowed(URI destination) {
    if (!"https".equals(destination.getScheme()) || destination.getHost() == null) {
      throw ApplicationProblem.invalid("webhook_url");
    }
    if (destination.getRawUserInfo() != null || destination.getRawFragment() != null) {
      throw ApplicationProblem.invalid("webhook_url");
    }
    if (destination.getPort() != -1 && destination.getPort() != 443) {
      throw ApplicationProblem.invalid("webhook_url");
    }
    String host;
    try {
      host = safeHost(destination.getHost());
    } catch (IllegalArgumentException exception) {
      throw ApplicationProblem.invalid("webhook_url");
    }
    if (!hosts.contains(host)) {
      throw ApplicationProblem.invalid("webhook_url");
    }
  }

  private static String safeHost(String value) {
    String host = value.toLowerCase(Locale.ROOT);
    if (host.length() > 253 || !host.matches("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?")) {
      throw new IllegalArgumentException("Invalid destination host");
    }
    if (!host.contains(".") || host.endsWith(".localhost") || host.matches("[0-9.]+")) {
      throw new IllegalArgumentException("Invalid destination host");
    }
    for (String label : host.split("\\.", -1)) {
      if (label.length() > 63 || !label.matches("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?")) {
        throw new IllegalArgumentException("Invalid destination host");
      }
    }
    return host;
  }
}
