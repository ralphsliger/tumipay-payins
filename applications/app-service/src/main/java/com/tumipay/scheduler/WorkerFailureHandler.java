package com.tumipay.scheduler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.util.ErrorHandler;

public final class WorkerFailureHandler implements ErrorHandler {

  private static final Logger LOGGER = LoggerFactory.getLogger(WorkerFailureHandler.class);

  @Override
  public void handleError(Throwable failure) {
    Throwable classified = translated(failure);
    if (isTransient(classified)) {
      LOGGER.warn(
          "Worker cycle rolled back after a transient {} and its work is retried on the next cycle",
          classified.getClass().getSimpleName());
      return;
    }
    LOGGER.error("Worker cycle failed unexpectedly", failure);
  }

  private static boolean isTransient(Throwable failure) {
    return failure instanceof TransactionTimedOutException
        || failure instanceof CannotCreateTransactionException
        || failure instanceof TransientDataAccessException;
  }

  private static Throwable translated(Throwable failure) {
    if (!(failure instanceof RuntimeException runtimeFailure)) {
      return failure;
    }
    DataAccessException dataAccessFailure =
        EntityManagerFactoryUtils.convertJpaAccessExceptionIfPossible(runtimeFailure);
    return dataAccessFailure == null ? failure : dataAccessFailure;
  }
}
