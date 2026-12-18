package com.tumipay.model.creation;

import com.tumipay.model.asset.AssetDeployment;
import java.util.UUID;

public record AllocationLease(
    UUID payInId, UUID merchantId, AssetDeployment deployment, long token, int attempt) {}
