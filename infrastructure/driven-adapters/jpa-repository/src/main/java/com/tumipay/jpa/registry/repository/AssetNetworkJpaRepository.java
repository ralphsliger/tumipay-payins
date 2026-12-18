package com.tumipay.jpa.registry.repository;

import com.tumipay.jpa.registry.entity.AssetNetworkEntity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssetNetworkJpaRepository extends JpaRepository<AssetNetworkEntity, UUID> {

  Optional<AssetNetworkEntity> findByNetworkCodeAndAssetCodeAndActiveTrue(
      String networkCode, String assetCode);
}
