package com.tumipay.model.asset;

import com.tumipay.model.exception.DomainRuleViolation;
import java.util.Objects;

public record SupportedAsset(AssetDeployment deployment, ConfirmationPolicy confirmationPolicy) {

  public SupportedAsset {
    Objects.requireNonNull(deployment);
    Objects.requireNonNull(confirmationPolicy);
    if (!deployment.networkCode().equals(confirmationPolicy.networkCode())) {
      throw new DomainRuleViolation("Deployment and confirmation policy networks must match");
    }
  }
}
