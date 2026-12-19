package com.tumipay.persistence.registry;

import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.merchant.gateways.MerchantDirectory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.util.UUID;

public final class JpaMerchantDirectory implements MerchantDirectory {

  private final EntityManager entityManager;

  public JpaMerchantDirectory(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @Override
  public boolean exists(UUID merchantId) {
    try {
      return (boolean)
          entityManager
              .createNativeQuery("SELECT EXISTS(SELECT 1 FROM merchant WHERE id = :id AND active)")
              .setParameter("id", merchantId)
              .getSingleResult();
    } catch (PersistenceException exception) {
      throw new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
    }
  }
}
