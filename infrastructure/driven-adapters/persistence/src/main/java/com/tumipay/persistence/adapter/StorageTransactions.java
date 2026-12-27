package com.tumipay.persistence.adapter;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class StorageTransactions {

  private static final int TIMEOUT_SECONDS = 5;

  private StorageTransactions() {}

  static TransactionTemplate independentWrite(PlatformTransactionManager transactions) {
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    transaction.setTimeout(TIMEOUT_SECONDS);
    return transaction;
  }

  static TransactionTemplate snapshotRead(PlatformTransactionManager transactions) {
    TransactionTemplate transaction = independentWrite(transactions);
    transaction.setReadOnly(true);
    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    return transaction;
  }
}
