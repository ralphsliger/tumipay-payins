package com.tumipay.model.merchant.gateways;

import java.util.UUID;

public interface MerchantDirectory {

  boolean exists(UUID merchantId);
}
