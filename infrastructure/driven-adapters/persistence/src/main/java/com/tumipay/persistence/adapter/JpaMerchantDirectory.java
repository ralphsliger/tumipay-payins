package com.tumipay.persistence.adapter;

import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.merchant.gateways.MerchantDirectory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class JpaMerchantDirectory implements MerchantDirectory {

  private final EntityManager entityManager;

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
