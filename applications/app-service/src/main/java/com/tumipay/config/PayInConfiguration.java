package com.tumipay.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tumipay.api.response.CreationReplies;
import com.tumipay.api.response.CreationReply;
import com.tumipay.custody.DeterministicCustodyProvider;
import com.tumipay.notification.ExactHttpsWebhookDestinations;
import com.tumipay.persistence.adapter.JpaAssetRegistry;
import com.tumipay.persistence.adapter.JpaCreationStore;
import com.tumipay.persistence.adapter.JpaMerchantDirectory;
import com.tumipay.persistence.adapter.JpaPayInReadStore;
import com.tumipay.persistence.payload.CreationPayloads;
import com.tumipay.persistence.payload.StoredCreationReply;
import com.tumipay.usecase.creation.AllocateDepositAddressUseCase;
import com.tumipay.usecase.creation.CreatePayInUseCase;
import com.tumipay.usecase.creation.RecoverPayInCreationUseCase;
import com.tumipay.usecase.payin.QueryPayInUseCase;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class PayInConfiguration {

  @Bean
  public EntityManager payInEntityManager(EntityManagerFactory factory) {
    return SharedEntityManagerCreator.createSharedEntityManager(factory);
  }

  @Bean
  public JpaAssetRegistry assetRegistry(EntityManager payInEntityManager) {
    return new JpaAssetRegistry(payInEntityManager);
  }

  @Bean
  public CreationPayloads creationPayloads(ObjectMapper json) {
    return new JsonCreationPayloads(json);
  }

  @Bean
  public JpaCreationStore creationStore(
      EntityManager payInEntityManager,
      PlatformTransactionManager transactions,
      JpaAssetRegistry assetRegistry,
      Clock clock,
      CreationPayloads creationPayloads,
      PayInProperties properties) {
    return new JpaCreationStore(
        payInEntityManager,
        transactions,
        assetRegistry,
        clock,
        creationPayloads,
        properties.allocationAttempts(),
        properties.allocationLease());
  }

  @Bean
  public AllocateDepositAddressUseCase allocateDepositAddressUseCase(
      JpaCreationStore creationStore, PayInProperties properties, Clock clock) {
    return new AllocateDepositAddressUseCase(
        creationStore, new DeterministicCustodyProvider(properties.custodyMode()), clock);
  }

  @Bean
  public CreatePayInUseCase createPayInUseCase(
      JpaCreationStore creationStore,
      JpaAssetRegistry assetRegistry,
      EntityManager payInEntityManager,
      AllocateDepositAddressUseCase allocation,
      Clock clock,
      PayInProperties properties) {
    return new CreatePayInUseCase(
        creationStore,
        assetRegistry,
        new JpaMerchantDirectory(payInEntityManager),
        new ExactHttpsWebhookDestinations(properties.webhookAllowedHosts()),
        allocation,
        clock,
        UUID::randomUUID,
        properties.defaultExpirationMinutes());
  }

  @Bean
  public QueryPayInUseCase queryPayInUseCase(
      EntityManager payInEntityManager,
      JpaAssetRegistry assetRegistry,
      PlatformTransactionManager transactions) {
    return new QueryPayInUseCase(
        new JpaPayInReadStore(payInEntityManager, assetRegistry, transactions));
  }

  @Bean
  public CreationReplies creationReplies(JpaCreationStore creationStore) {
    return payInId -> reply(creationStore.storedReply(payInId));
  }

  @Bean
  CreationRecoveryJob creationRecoveryJob(
      JpaCreationStore creationStore,
      AllocateDepositAddressUseCase allocation,
      Clock clock,
      PayInProperties properties) {
    return new CreationRecoveryJob(
        new RecoverPayInCreationUseCase(creationStore, allocation, clock),
        properties.recoveryBatchSize());
  }

  private static CreationReply reply(StoredCreationReply stored) {
    return new CreationReply(stored.status(), stored.body());
  }
}
