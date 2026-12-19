package com.tumipay.api.custodyevent;

import java.io.Serial;

public final class UnsupportedContentEncoding extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public UnsupportedContentEncoding() {
    super("Only identity content encoding is accepted", null, false, false);
  }
}
