package com.tumipay.api.custodyevent;

import java.io.Serial;

public final class ProviderEventConflict extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public ProviderEventConflict() {
    super("Provider event identifier was reused with different bytes", null, false, false);
  }
}
