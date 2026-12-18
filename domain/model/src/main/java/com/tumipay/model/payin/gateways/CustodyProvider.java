package com.tumipay.model.payin.gateways;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.payin.AddressAllocation;
import java.util.UUID;

public interface CustodyProvider {

  AddressAllocation allocateDepositAddress(
      UUID payInId, UUID merchantId, AssetDeployment deployment);
}
