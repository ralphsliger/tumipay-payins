package com.tumipay.model.asset.gateways;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.SupportedAsset;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

public interface AssetRegistry {

  Optional<SupportedAsset> findEnabled(String assetCode, String networkCode);

  /** Includes immutable retired deployments referenced by existing orders and journals. */
  Optional<AssetDeployment> findDeployment(UUID deploymentId);

  /** Includes registered historical precision so existing liability is never rounded down. */
  OptionalInt maximumDecimals(String assetCode);
}
