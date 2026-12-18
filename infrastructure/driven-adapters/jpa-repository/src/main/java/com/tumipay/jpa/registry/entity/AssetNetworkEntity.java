package com.tumipay.jpa.registry.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigInteger;
import java.util.UUID;

@Entity
@Table(name = "asset_network")
public class AssetNetworkEntity {

  @Id private UUID id;

  @Column(name = "asset_code", nullable = false)
  private String assetCode;

  @Column(name = "network_code", nullable = false)
  private String networkCode;

  @Column(name = "token_identifier", nullable = false)
  private String tokenIdentifier;

  @Column(name = "deployment_version", nullable = false)
  private int deploymentVersion;

  @Column(nullable = false)
  private int decimals;

  @Column(name = "max_amount", nullable = false, precision = 78, scale = 0)
  private BigInteger maxAmount;

  @Column(nullable = false)
  private boolean active;

  protected AssetNetworkEntity() {}

  public UUID getId() {
    return id;
  }

  public String getAssetCode() {
    return assetCode;
  }

  public String getNetworkCode() {
    return networkCode;
  }

  public String getTokenIdentifier() {
    return tokenIdentifier;
  }

  public int getDeploymentVersion() {
    return deploymentVersion;
  }

  public int getDecimals() {
    return decimals;
  }

  public BigInteger getMaxAmount() {
    return maxAmount;
  }

  public boolean isActive() {
    return active;
  }
}
