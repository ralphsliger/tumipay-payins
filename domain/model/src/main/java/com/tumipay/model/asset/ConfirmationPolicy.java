package com.tumipay.model.asset;

import com.tumipay.model.exception.DomainRuleViolation;

public record ConfirmationPolicy(String networkCode, int requiredConfirmations) {

  private static final int MAX_REQUIRED_CONFIRMATIONS = 1_000_000;

  public ConfirmationPolicy {
    if (networkCode == null || !networkCode.matches("[A-Z][A-Z0-9_]{0,31}")) {
      throw new DomainRuleViolation("Confirmation policy requires a canonical network");
    }
    if (requiredConfirmations < 1 || requiredConfirmations > MAX_REQUIRED_CONFIRMATIONS) {
      throw new DomainRuleViolation("Required confirmations must be within configured bounds");
    }
  }

  public boolean isSatisfiedBy(int confirmations) {
    if (confirmations < 0) {
      throw new DomainRuleViolation("Confirmations cannot be negative");
    }
    return confirmations >= requiredConfirmations;
  }
}
