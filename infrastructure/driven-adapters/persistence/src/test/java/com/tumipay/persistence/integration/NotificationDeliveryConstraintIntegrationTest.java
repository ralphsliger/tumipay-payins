package com.tumipay.persistence.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.fixture.PostgreSqlCreationFixture;
import com.tumipay.persistence.fixture.PostgreSqlIntegrationTest;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@PostgreSqlIntegrationTest
class NotificationDeliveryConstraintIntegrationTest {

  private static final UUID ORDER = new UUID(0, 201);
  private static PostgreSqlCreationFixture database;

  @BeforeAll
  static void openDatabase() throws SQLException {
    database = new PostgreSqlCreationFixture();
  }

  @AfterAll
  static void closeDatabase() {
    if (database != null) {
      database.close();
    }
  }

  @BeforeEach
  void resetDatabase() throws SQLException {
    database.reset();
    database.createAllocatedOrder(ORDER);
  }

  @Test
  void everyNotificationGetsOnePendingDeliveryDueAtItsTransition() throws SQLException {
    assertThat(
            database.text(
                """
                SELECT string_agg(d.sequence || ':' || d.status || ':' || d.attempts || ':'
                    || (d.next_attempt_at = h.changed_at), ',' ORDER BY d.sequence)
                FROM notification_delivery d
                JOIN outbox_notification o ON o.id = d.notification_id
                JOIN state_history h ON h.id = o.history_id
                WHERE d.pay_in_id = ?
                """,
                ORDER))
        .isEqualTo("1:PENDING:0:true,2:PENDING:0:true");
  }

  @Test
  void runtimeCannotReviveAStoppedNotification() throws SQLException {
    UUID notification = firstNotification();
    database.executeAsRuntime(
        "UPDATE notification_delivery SET status = 'EXHAUSTED', attempts = 8 WHERE notification_id = ?",
        notification);

    assertSqlState(
        () ->
            database.executeAsRuntime(
                "UPDATE notification_delivery SET status = 'PENDING' WHERE notification_id = ?",
                notification),
        "42501");
    assertSqlState(
        () ->
            database.executeAsRuntime(
                "SELECT redrive_notification(?, 'incident-001')", notification),
        "42501");
    assertThat(statusOf(notification)).isEqualTo("EXHAUSTED:8");
  }

  @Test
  void operatorRedriveIsAuditedAndAdvancesTheFencingToken() throws SQLException {
    UUID notification = firstNotification();
    database.executeAsRuntime(
        "UPDATE notification_delivery SET status = 'FAILED', attempts = 3, lease_token = 3 WHERE notification_id = ?",
        notification);

    assertSqlState(
        () -> database.execute("SELECT redrive_notification(?, 'bad reference')", notification),
        "22023");
    database.execute("SELECT redrive_notification(?, 'incident-001')", notification);

    assertThat(statusOf(notification)).isEqualTo("PENDING:0");
    assertThat(
            database.text(
                "SELECT lease_token FROM notification_delivery WHERE notification_id = ?",
                notification))
        .isEqualTo("4");
    assertThat(
            database.text(
                """
                SELECT previous_status || ':' || previous_attempts || ':' || previous_token || ':'
                    || operator_reference
                FROM notification_redrive WHERE notification_id = ?
                """,
                notification))
        .isEqualTo("FAILED:3:3:incident-001");
    assertSqlState(
        () -> database.execute("SELECT redrive_notification(?, 'incident-002')", notification),
        "55000");
  }

  @Test
  void deliveredIsFinalAndDeliveryIdentityAndFencingCannotRegress() throws SQLException {
    UUID notification = firstNotification();
    database.executeAsRuntime(
        "UPDATE notification_delivery SET lease_token = 2 WHERE notification_id = ?", notification);

    assertSqlState(
        () ->
            database.executeAsRuntime(
                "UPDATE notification_delivery SET lease_token = 1 WHERE notification_id = ?",
                notification),
        "55000");
    assertSqlState(
        () ->
            database.executeAsRuntime(
                "UPDATE notification_delivery SET sequence = 9 WHERE notification_id = ?",
                notification),
        "55000");
    database.executeAsRuntime(
        "UPDATE notification_delivery SET status = 'DELIVERED', delivered_at = now() WHERE notification_id = ?",
        notification);
    assertSqlState(
        () ->
            database.execute(
                "UPDATE notification_delivery SET status = 'PENDING', delivered_at = NULL WHERE notification_id = ?",
                notification),
        "55000");
    assertSqlState(
        () ->
            database.execute(
                "DELETE FROM notification_delivery WHERE notification_id = ?", notification),
        "55000");
  }

  @Test
  void attemptAuditIsImmutableAndRecordedOncePerToken() throws SQLException {
    UUID notification = firstNotification();
    String insert =
        """
        INSERT INTO notification_attempt
            (notification_id, attempt, lease_token, outcome, http_status, failure_category, finished_at)
        VALUES (?, 1, 1, 'RETRY', 503, 'HTTP_STATUS', now())
        """;
    database.executeAsRuntime(insert, notification);

    assertSqlState(() -> database.executeAsRuntime(insert, notification), "23505");
    assertSqlState(
        () ->
            database.executeAsRuntime(
                """
                INSERT INTO notification_attempt
                    (notification_id, attempt, lease_token, outcome, finished_at)
                VALUES (?, 2, 2, 'FAILED', now())
                """,
                notification),
        "23514");
    assertImmutable(
        () -> database.execute("UPDATE notification_attempt SET http_status = 200"),
        "Notification outbox records are immutable: notification_attempt rows cannot be updated or deleted");
    assertImmutable(
        () -> database.execute("DELETE FROM notification_attempt"),
        "Notification outbox records are immutable: notification_attempt rows cannot be updated or deleted");
    assertImmutable(
        () -> database.execute("UPDATE outbox_notification SET destination = destination"),
        "Notification outbox records are immutable: outbox_notification rows cannot be updated or deleted");
  }

  @Test
  void operatorRedrivesOnlyStoppedCustodyReceiptsWithAudit() throws SQLException {
    UUID receipt = exhaustedReceipt();

    assertSqlState(
        () -> database.executeAsRuntime("SELECT redrive_custody_event(?, 'incident-003')", receipt),
        "42501");
    database.execute("SELECT redrive_custody_event(?, 'incident-003')", receipt);

    assertThat(
            database.text(
                "SELECT status || ':' || attempts || ':' || (processed_at IS NULL) FROM custody_event WHERE id = ?",
                receipt))
        .isEqualTo("PENDING:0:true");
    assertThat(
            database.text(
                "SELECT previous_status || ':' || previous_attempts FROM custody_event_redrive WHERE receipt_id = ?",
                receipt))
        .isEqualTo("EXHAUSTED:8");
    assertSqlState(
        () -> database.execute("SELECT redrive_custody_event(?, 'incident-004')", receipt),
        "55000");
    assertImmutable(
        () -> database.execute("DELETE FROM custody_event_redrive"),
        "Custody inbox audit records are immutable: custody_event_redrive rows cannot be updated or deleted");
  }

  private static UUID exhaustedReceipt() throws SQLException {
    Instant occurredAt = PostgreSqlCreationFixture.START.plusSeconds(60);
    database.clock.set(occurredAt.plusSeconds(30));
    CustodyEvent event =
        new CustodyEvent(
            "stuck",
            CustodyEventType.TRANSFER_DETECTED,
            TransferIdentity.evm("ETHEREUM", "0x" + "c".repeat(64), 0),
            ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
            ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(ORDER)),
            Optional.of("USDC"),
            Optional.empty(),
            MinorUnits.parse("100000000"),
            100,
            3,
            occurredAt,
            occurredAt.plusSeconds(30));
    UUID receipt =
        new IngestCustodyEventUseCase(
                database.custodyEvents(), database.assets, database.clock, "SIMULATED_CUSTODY")
            .ingest(event, "stuck".getBytes(StandardCharsets.UTF_8))
            .receiptId();
    database.executeAsRuntime(
        "UPDATE custody_event SET status = 'EXHAUSTED', attempts = 8, processed_at = received_at WHERE id = ?",
        receipt);
    return receipt;
  }

  private static UUID firstNotification() throws SQLException {
    return UUID.fromString(
        database.text(
            "SELECT notification_id FROM notification_delivery WHERE pay_in_id = ? AND sequence = 1",
            ORDER));
  }

  private static String statusOf(UUID notification) throws SQLException {
    return database.text(
        "SELECT status || ':' || attempts FROM notification_delivery WHERE notification_id = ?",
        notification);
  }

  private static void assertImmutable(ThrowingCallable call, String message) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            SQLException.class,
            error -> {
              assertThat(error.getSQLState()).isEqualTo("55000");
              assertThat(error.getMessage()).contains(message);
            });
  }

  private static void assertSqlState(ThrowingCallable call, String state) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo(state));
  }
}
