package com.tumipay.config;

import com.tumipay.persistence.ledger.JpaJournalQuery;
import com.tumipay.persistence.registry.JpaAssetRegistry;
import com.tumipay.persistence.registry.JpaMerchantDirectory;
import com.tumipay.usecase.querymerchantbalance.QueryMerchantBalanceUseCase;
import jakarta.persistence.EntityManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class MerchantBalanceConfiguration {

  @Bean
  public QueryMerchantBalanceUseCase queryMerchantBalanceUseCase(
      EntityManager payInEntityManager, JpaAssetRegistry assetRegistry) {
    return new QueryMerchantBalanceUseCase(
        new JpaMerchantDirectory(payInEntityManager),
        assetRegistry,
        new JpaJournalQuery(payInEntityManager));
  }
}
