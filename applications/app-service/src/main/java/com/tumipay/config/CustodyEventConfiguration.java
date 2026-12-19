package com.tumipay.config;

import com.tumipay.api.custodyevent.CustodySignatureVerifier;
import com.tumipay.persistence.creation.CreationPayloads;
import com.tumipay.persistence.custodyevent.JpaCustodyEventRepository;
import com.tumipay.persistence.custodyevent.JpaCustodyEventWork;
import com.tumipay.persistence.registry.JpaAssetRegistry;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import com.tumipay.usecase.processcustodyevents.ProcessCustodyEventsUseCase;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
public class CustodyEventConfiguration {

  @Bean
  public CustodySignatureVerifier custodySignatureVerifier(CustodyEventProperties properties) {
    return new CustodySignatureVerifier(properties.webhookSecretBytes());
  }

  @Bean
  public IngestCustodyEventUseCase ingestCustodyEventUseCase(
      EntityManager payInEntityManager,
      PlatformTransactionManager transactions,
      JpaAssetRegistry assetRegistry,
      Clock clock,
      CustodyEventProperties properties) {
    return new IngestCustodyEventUseCase(
        new JpaCustodyEventRepository(payInEntityManager, transactions),
        assetRegistry,
        clock,
        properties.providerCode());
  }

  @Bean
  public ProcessCustodyEventsUseCase processCustodyEventsUseCase(
      EntityManager payInEntityManager,
      PlatformTransactionManager transactions,
      JpaAssetRegistry assetRegistry,
      Clock clock,
      CreationPayloads creationPayloads,
      CustodyEventProperties properties) {
    return new ProcessCustodyEventsUseCase(
        new JpaCustodyEventWork(
            payInEntityManager,
            transactions,
            assetRegistry,
            clock,
            creationPayloads,
            properties.attempts(),
            properties.lease()),
        clock,
        properties.batchSize(),
        properties.attempts(),
        UUID::randomUUID);
  }

  @Bean
  CustodyEventProcessingJob custodyEventProcessingJob(ProcessCustodyEventsUseCase processing) {
    return new CustodyEventProcessingJob(processing);
  }
}
