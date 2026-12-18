package com.tumipay.model.creation.gateways;

import java.net.URI;

public interface WebhookDestinations {

  void requireAllowed(URI destination);
}
