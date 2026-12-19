package com.tumipay.persistence.adapter;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.ConfirmationPolicy;
import com.tumipay.model.asset.SupportedAsset;
import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.persistence.mapper.AssetDeploymentMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

public final class JpaAssetRegistry implements AssetRegistry {

  private static final String DEPLOYMENT_COLUMNS =
      "SELECT a.id, a.asset_code, a.network_code, a.token_identifier, "
          + "a.deployment_version, a.decimals, a.max_amount, n.required_confirmations "
          + "FROM asset_network a JOIN network n ON n.code = a.network_code ";

  private final EntityManager entityManager;

  public JpaAssetRegistry(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @Override
  public Optional<SupportedAsset> findEnabled(String assetCode, String networkCode) {
    try {
      List<Object[]> rows =
          entityManager
              .createNativeQuery(
                  DEPLOYMENT_COLUMNS
                      + "WHERE a.asset_code = :asset AND a.network_code = :network "
                      + "AND a.active AND n.enabled",
                  Object[].class)
              .setParameter("asset", assetCode)
              .setParameter("network", networkCode)
              .getResultList();
      return rows.stream()
          .findFirst()
          .map(
              row ->
                  new SupportedAsset(
                      AssetDeploymentMapper.fromRow(row),
                      new ConfirmationPolicy((String) row[2], ((Number) row[7]).intValue())));
    } catch (PersistenceException exception) {
      throw new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
    }
  }

  @Override
  public Optional<AssetDeployment> findDeployment(UUID deploymentId) {
    try {
      List<Object[]> rows =
          entityManager
              .createNativeQuery(DEPLOYMENT_COLUMNS + "WHERE a.id = :id", Object[].class)
              .setParameter("id", deploymentId)
              .getResultList();
      return rows.stream().findFirst().map(AssetDeploymentMapper::fromRow);
    } catch (PersistenceException exception) {
      throw new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
    }
  }

  @Override
  public OptionalInt maximumDecimals(String assetCode) {
    try {
      Object value =
          entityManager
              .createNativeQuery(
                  "SELECT max(decimals) FROM asset_network WHERE asset_code = :asset")
              .setParameter("asset", assetCode)
              .getSingleResult();
      return value == null ? OptionalInt.empty() : OptionalInt.of(((Number) value).intValue());
    } catch (PersistenceException exception) {
      throw new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
    }
  }

  @Override
  public List<AssetDeployment> findActiveDeployments(String networkCode) {
    try {
      List<Object[]> rows =
          entityManager
              .createNativeQuery(
                  DEPLOYMENT_COLUMNS
                      + "WHERE a.network_code = :network AND a.active ORDER BY a.asset_code",
                  Object[].class)
              .setParameter("network", networkCode)
              .getResultList();
      return rows.stream().map(AssetDeploymentMapper::fromRow).toList();
    } catch (PersistenceException exception) {
      throw new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
    }
  }
}
