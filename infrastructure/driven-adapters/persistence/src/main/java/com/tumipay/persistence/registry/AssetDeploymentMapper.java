package com.tumipay.persistence.registry;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.money.MinorUnits;
import java.math.BigDecimal;
import java.util.UUID;

public final class AssetDeploymentMapper {

  private AssetDeploymentMapper() {}

  public static AssetDeployment fromRow(Object[] row) {
    return new AssetDeployment(
        (UUID) row[0],
        (String) row[1],
        (String) row[2],
        (String) row[3],
        ((Number) row[4]).intValue(),
        ((Number) row[5]).intValue(),
        new MinorUnits(((BigDecimal) row[6]).toBigIntegerExact()));
  }
}
