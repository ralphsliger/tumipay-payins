package com.tumipay.model.fixture;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.ConfirmationPolicy;
import com.tumipay.model.asset.SupportedAsset;
import com.tumipay.model.money.MinorUnits;
import java.util.UUID;

public final class AssetDeploymentFixture {

  private AssetDeploymentFixture() {}

  public static AssetDeployment ethereumUsdc() {
    return new AssetDeployment(
        UUID.fromString("00000000-0000-4000-8000-000000000001"),
        "USDC",
        "ETHEREUM",
        "0x0000000000000000000000000000000000000001",
        1,
        6,
        new MinorUnits(MinorUnits.MAX_VALUE));
  }

  public static AssetDeployment polygonUsdc() {
    return new AssetDeployment(
        UUID.fromString("00000000-0000-4000-8000-000000000003"),
        "USDC",
        "POLYGON",
        "0x0000000000000000000000000000000000000003",
        1,
        6,
        new MinorUnits(MinorUnits.MAX_VALUE));
  }

  public static SupportedAsset supportedEthereumUsdc() {
    return new SupportedAsset(ethereumUsdc(), new ConfirmationPolicy("ETHEREUM", 12));
  }
}
