package com.tumipay.model.transfer;

import com.tumipay.model.exception.DomainRuleViolation;
import java.util.Locale;

public record ChainAddress(String networkCode, String value) {

  public ChainAddress {
    if (networkCode == null || !networkCode.matches("[A-Z][A-Z0-9_]{0,31}")) {
      throw new DomainRuleViolation("Address requires a canonical network");
    }
    if (value == null || value.isBlank() || value.length() > 512 || !value.equals(value.strip())) {
      throw new DomainRuleViolation("Address must be canonical and bounded");
    }
  }

  public static ChainAddress evm(String networkCode, String value) {
    if (value == null || !value.matches("(?i)0x[0-9a-f]{40}")) {
      throw new DomainRuleViolation("EVM address must contain exactly 20 bytes");
    }
    return new ChainAddress(networkCode, value.toLowerCase(Locale.ROOT));
  }
}
