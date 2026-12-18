package com.tumipay.api.custodyevent;

import java.io.Serial;

public final class CustodyEventTooLarge extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public CustodyEventTooLarge() {
    super("Custody event body exceeds the accepted size", null, false, false);
  }
}
