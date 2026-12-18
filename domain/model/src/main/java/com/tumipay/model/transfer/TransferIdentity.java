package com.tumipay.model.transfer;

import com.tumipay.model.exception.DomainRuleViolation;
import java.util.Locale;

public record TransferIdentity(String networkCode, String transactionHash, int logIndex) {

  public TransferIdentity {
    if (networkCode == null || !networkCode.matches("[A-Z][A-Z0-9_]{0,31}")) {
      throw new DomainRuleViolation("Transfer identity requires a canonical network");
    }
    if (transactionHash == null
        || transactionHash.isBlank()
        || transactionHash.length() > 128
        || !transactionHash.equals(transactionHash.strip())) {
      throw new DomainRuleViolation("Transaction reference must be canonical and bounded");
    }
    if (logIndex < 0) {
      throw new DomainRuleViolation("Transfer event index cannot be negative");
    }
  }

  public static TransferIdentity evm(String networkCode, String transactionHash, int logIndex) {
    if (transactionHash == null || !transactionHash.matches("(?i)0x[0-9a-f]{64}")) {
      throw new DomainRuleViolation("EVM transaction hash must contain exactly 32 bytes");
    }
    return new TransferIdentity(networkCode, transactionHash.toLowerCase(Locale.ROOT), logIndex);
  }
}
