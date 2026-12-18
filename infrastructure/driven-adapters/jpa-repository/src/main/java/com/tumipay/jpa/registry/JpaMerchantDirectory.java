package com.tumipay.jpa.registry;

import com.tumipay.model.creation.CreationProblem;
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
      throw new CreationProblem(CreationProblem.Kind.STORAGE_UNAVAILABLE);
    }
  }
}
