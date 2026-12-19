package com.tumipay.notification;

import java.io.Serial;
import java.net.UnknownHostException;

final class NonPublicDestination extends UnknownHostException {

  @Serial private static final long serialVersionUID = 1L;

  NonPublicDestination() {
    super("Destination does not resolve exclusively to public addresses");
  }
}
