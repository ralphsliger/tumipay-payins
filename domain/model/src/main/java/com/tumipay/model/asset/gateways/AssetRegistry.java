package com.tumipay.model.asset.gateways;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.SupportedAsset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

public interface AssetRegistry {

  Optional<SupportedAsset> findEnabled(String assetCode, String networkCode);

  Optional<AssetDeployment> findDeployment(UUID deploymentId);

  OptionalInt maximumDecimals(String assetCode);

  List<AssetDeployment> findActiveDeployments(String networkCode);
}
