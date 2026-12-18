package com.tumipay.api.custodyevent;

import java.io.Serial;

public final class InvalidCustodySignature extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public InvalidCustodySignature() {
    super("Custody signature is missing or invalid", null, false, false);
  }
}
