package com.tumipay.persistence.exception;

import com.tumipay.model.exception.ApplicationProblem;
import jakarta.persistence.PersistenceException;
import java.sql.SQLException;

public final class StorageFailure {

  private static final String UNIQUE_VIOLATION = "23505";

  private StorageFailure() {}

  public static ApplicationProblem unavailable() {
    return new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
  }

  public static boolean isUniqueViolation(PersistenceException exception) {
    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState())) {
        return true;
      }
    }
    return false;
  }
}
