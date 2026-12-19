package com.tumipay.model.merchant.gateways;

import java.net.URI;

public interface WebhookDestinations {

  void requireAllowed(URI destination);
}
