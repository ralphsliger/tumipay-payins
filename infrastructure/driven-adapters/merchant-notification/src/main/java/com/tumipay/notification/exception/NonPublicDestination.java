package com.tumipay.notification.exception;

import java.io.Serial;
import java.net.UnknownHostException;

public final class NonPublicDestination extends UnknownHostException {

  @Serial private static final long serialVersionUID = 1L;

  public NonPublicDestination() {
    super("Destination does not resolve exclusively to public addresses");
  }
}
