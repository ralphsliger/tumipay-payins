package com.tumipay.model.custodyevent;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.exception.DomainRuleViolation;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

public record ReceivedCustodyEvent(
    String providerCode,
    CustodyEvent event,
    byte[] body,
    Optional<AssetDeployment> deployment,
    Instant receivedAt) {

  public static final int MAX_BODY_BYTES = 32768;

  public ReceivedCustodyEvent {
    if (providerCode == null || !providerCode.matches("[A-Z][A-Z0-9_]{0,63}")) {
      throw new DomainRuleViolation("Provider code must be a canonical identifier");
    }
    Objects.requireNonNull(event);
    Objects.requireNonNull(deployment);
    Objects.requireNonNull(receivedAt);
    if (body == null || body.length == 0 || body.length > MAX_BODY_BYTES) {
      throw new DomainRuleViolation("Received event body must be present and bounded");
    }
    body = body.clone();
    deployment.ifPresent(
        resolved -> {
          if (!event.isDescribedBy(resolved)) {
            throw new DomainRuleViolation("Resolved deployment must describe the observation");
          }
        });
  }

  @Override
  public byte[] body() {
    return body.clone();
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof ReceivedCustodyEvent received
        && providerCode.equals(received.providerCode)
        && event.equals(received.event)
        && Arrays.equals(body, received.body)
        && deployment.equals(received.deployment)
        && receivedAt.equals(received.receivedAt);
  }

  @Override
  public int hashCode() {
    return Objects.hash(providerCode, event, Arrays.hashCode(body), deployment, receivedAt);
  }

  @Override
  public String toString() {
    return "ReceivedCustodyEvent[" + providerCode + ", " + event.eventId() + "]";
  }
}
