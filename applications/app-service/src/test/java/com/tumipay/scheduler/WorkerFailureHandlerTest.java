package com.tumipay.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.QueryTimeoutException;
import java.sql.SQLException;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;

class WorkerFailureHandlerTest {

  private final Logger logger = (Logger) LoggerFactory.getLogger(WorkerFailureHandler.class);
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  @BeforeEach
  void captureLogs() {
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void releaseLogs() {
    logger.detachAppender(appender);
    appender.stop();
  }

  static Stream<Arguments> transientFailures() {
    return Stream.of(
        Arguments.of(
            new QueryTimeoutException(
                "JDBC exception executing SQL",
                new SQLException("canceling statement due to user request", "57014")),
            "QueryTimeoutException"),
        Arguments.of(new LockTimeoutException("lock not available"), "CannotAcquireLockException"),
        Arguments.of(
            new TransactionTimedOutException("Transaction timed out"),
            "TransactionTimedOutException"),
        Arguments.of(
            new CannotCreateTransactionException("Connection is not available"),
            "CannotCreateTransactionException"));
  }

  static Stream<Throwable> unexpectedFailures() {
    return Stream.of(
        new NullPointerException("defect"),
        new IllegalStateException("broken invariant"),
        new PersistenceException("constraint violated"),
        new AssertionError("impossible state"));
  }

  @ParameterizedTest
  @MethodSource("transientFailures")
  void logsTransientInfrastructureFailuresOnceAtWarnWithoutAStackTrace(
      Throwable failure, String classification) {
    new WorkerFailureHandler().handleError(failure);

    List<ILoggingEvent> events = List.copyOf(appender.list);
    assertThat(events).hasSize(1);
    assertThat(events.getFirst().getLevel()).isEqualTo(Level.WARN);
    assertThat(events.getFirst().getFormattedMessage())
        .isEqualTo(
            "Worker cycle rolled back after a transient "
                + classification
                + " and its work is retried on the next cycle");
    assertThat(events.getFirst().getThrowableProxy()).isNull();
  }

  @ParameterizedTest
  @MethodSource("unexpectedFailures")
  void logsEveryOtherFailureAtErrorWithItsStackTrace(Throwable failure) {
    new WorkerFailureHandler().handleError(failure);

    List<ILoggingEvent> events = List.copyOf(appender.list);
    assertThat(events).hasSize(1);
    assertThat(events.getFirst().getLevel()).isEqualTo(Level.ERROR);
    assertThat(events.getFirst().getFormattedMessage())
        .isEqualTo("Worker cycle failed unexpectedly");
    assertThat(events.getFirst().getThrowableProxy().getClassName())
        .isEqualTo(failure.getClass().getName());
  }
}
