package com.tumipay.model.ledger;

import java.io.Serial;

public final class LedgerInvariantViolation extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public LedgerInvariantViolation(String message) {
    super(message);
  }
}
