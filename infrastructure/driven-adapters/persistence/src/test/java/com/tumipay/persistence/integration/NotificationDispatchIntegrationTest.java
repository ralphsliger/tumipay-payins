package com.tumipay.persistence.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.notificationdelivery.DeliveryResult;
import com.tumipay.model.notificationdelivery.DeliveryStatus;
import com.tumipay.model.notificationdelivery.NotificationDelivery;
import com.tumipay.model.notificationdelivery.RetryPolicy;
import com.tumipay.model.notificationdelivery.StoppedNotification;
import com.tumipay.model.notificationdelivery.gateways.MerchantWebhookSender;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.adapter.JpaNotificationDeliveries;
import com.tumipay.persistence.adapter.JpaOperationalBacklog;
import com.tumipay.persistence.fixture.PostgreSqlCreationFixture;
import com.tumipay.persistence.fixture.PostgreSqlIntegrationTest;
import com.tumipay.usecase.dispatchnotifications.DispatchNotificationsUseCase;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import com.tumipay.usecase.processcustodyevents.ProcessCustodyEventsUseCase;
import jakarta.persistence.QueryTimeoutException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@PostgreSqlIntegrationTest
class NotificationDispatchIntegrationTest {

  private static final UUID ORDER = new UUID(0, 301);
  private static final Duration LEASE = Duration.ofSeconds(30);
  private static final RetryPolicy RETRIES =
      new RetryPolicy(3, Duration.ofSeconds(1), Duration.ofSeconds(300));
  private static PostgreSqlCreationFixture database;
  private JpaNotificationDeliveries deliveries;
  private ScriptedMerchant merchant;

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
    deliveries = new JpaNotificationDeliveries(database.entityManager, database.transactions);
    merchant = new ScriptedMerchant(delivery -> DeliveryResult.ofStatus(200));
  }

  @Test
  void deliversEachNotificationOnceInOrderSequenceAndAuditsTheAttempt() throws SQLException {
    database.createAllocatedOrder(ORDER);

    DispatchNotificationsUseCase.DispatchReport report = dispatcher().dispatchDue();

    assertThat(report.sent()).isEqualTo(2);
    assertThat(merchant.sequences()).containsExactly(1L, 2L);
    assertThat(statuses(ORDER)).isEqualTo("1:DELIVERED:1,2:DELIVERED:1");
    assertThat(
            database.text(
                "SELECT string_agg(outcome || ':' || http_status, ',' ORDER BY attempt, lease_token) FROM notification_attempt"))
        .isEqualTo("DELIVERED:200,DELIVERED:200");
    assertThat(dispatcher().dispatchDue().sent()).isZero();
  }

  @Test
  void temporaryFailureRetriesAfterBackoffWithTheSameIdentityAndBytes() throws SQLException {
    database.createAllocatedOrder(ORDER);
    merchant = new ScriptedMerchant(delivery -> DeliveryResult.ofStatus(503));

    dispatcher().dispatchDue();
    String afterFailure = statuses(ORDER);
    Instant retryAt =
        Instant.parse(
            database
                .text(
                    "SELECT to_char(next_attempt_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') FROM notification_delivery WHERE sequence = 1")
                .trim());
    merchant.respondWith(delivery -> DeliveryResult.ofStatus(200));
    database.clock.set(retryAt.minusMillis(1));
    int early = dispatcher().dispatchDue().sent();
    database.clock.set(retryAt);
    dispatcher().dispatchDue();

    assertThat(afterFailure).isEqualTo("1:PENDING:1,2:PENDING:0");
    assertThat(retryAt).isEqualTo(PostgreSqlCreationFixture.START.plusMillis(500));
    assertThat(early).isZero();
    assertThat(statuses(ORDER)).isEqualTo("1:DELIVERED:2,2:DELIVERED:1");
    assertThat(merchant.sent().get(0).notificationId())
        .isEqualTo(merchant.sent().get(1).notificationId());
    assertThat(merchant.sent().get(0).payload()).isEqualTo(merchant.sent().get(1).payload());
  }

  @Test
  void permanentFailureStopsTheOrderStreamUntilAnAuditedRedrive() throws SQLException {
    database.createAllocatedOrder(ORDER);
    merchant = new ScriptedMerchant(delivery -> DeliveryResult.ofStatus(410));

    DispatchNotificationsUseCase.DispatchReport report = dispatcher().dispatchDue();
    database.clock.advance(Duration.ofMinutes(10));
    int blocked = dispatcher().dispatchDue().sent();
    merchant.respondWith(delivery -> DeliveryResult.ofStatus(200));
    database.execute("SELECT redrive_notification(?, 'incident-010')", firstNotification());
    dispatcher().dispatchDue();

    assertThat(report.stopped())
        .extracting(StoppedNotification::status)
        .containsExactly(DeliveryStatus.FAILED);
    assertThat(blocked).isZero();
    assertThat(statuses(ORDER)).isEqualTo("1:DELIVERED:1,2:DELIVERED:1");
    assertThat(
            database.text(
                "SELECT string_agg(outcome || ':' || failure_category, ',') FROM notification_attempt WHERE outcome <> 'DELIVERED'"))
        .isEqualTo("FAILED:HTTP_STATUS");
  }

  @Test
  void backlogExposesStoppedAndWaitingWorkWithTheOldestPendingAge() {
    database.createAllocatedOrder(ORDER);
    merchant = new ScriptedMerchant(delivery -> DeliveryResult.ofStatus(410));
    dispatcher().dispatchDue();
    database.clock.set(PostgreSqlCreationFixture.START.plus(Duration.ofMinutes(10)));
    JpaOperationalBacklog backlog =
        new JpaOperationalBacklog(database.entityManager, database.clock);

    assertThat(backlog.notifications("FAILED")).isEqualTo(1);
    assertThat(backlog.notifications("PENDING")).isEqualTo(1);
    assertThat(backlog.notifications("EXHAUSTED")).isZero();
    assertThat(backlog.custodyEvents("QUARANTINED")).isZero();
    assertThat(backlog.oldestPendingNotificationSeconds()).isEqualTo(600);
  }

  @Test
  void retriesStopAtTheAttemptLimitAsExhausted() throws SQLException {
    database.createAllocatedOrder(ORDER);
    merchant = new ScriptedMerchant(delivery -> DeliveryResult.transportFailure());
    List<StoppedNotification> stopped = new ArrayList<>();

    for (int tick = 0; tick < 5; tick++) {
      stopped.addAll(dispatcher().dispatchDue().stopped());
      database.clock.advance(Duration.ofMinutes(10));
    }

    assertThat(statuses(ORDER)).isEqualTo("1:EXHAUSTED:3,2:PENDING:0");
    assertThat(stopped)
        .containsExactly(
            new StoppedNotification(firstNotification(), ORDER, DeliveryStatus.EXHAUSTED));
    assertThat(merchant.sent()).hasSize(3);
  }

  @Test
  void workAbandonedByACrashedInstanceIsRecoveredAndTheStaleCompletionIsIgnored()
      throws SQLException {
    database.createAllocatedOrder(ORDER);
    NotificationDelivery abandoned =
        deliveries.claimNext(database.clock.instant(), LEASE, 3).orElseThrow();
    int beforeExpiry = dispatcher().dispatchDue().sent();

    database.clock.advance(LEASE);
    dispatcher().dispatchDue();
    boolean staleRecorded =
        deliveries.complete(
            RETRIES.complete(
                abandoned, DeliveryResult.ofStatus(500), database.clock.instant(), bound -> 0));

    assertThat(beforeExpiry).isZero();
    assertThat(staleRecorded).isFalse();
    assertThat(statuses(ORDER)).isEqualTo("1:DELIVERED:2,2:DELIVERED:1");
    assertThat(merchant.sent().getFirst().leaseToken()).isEqualTo(abandoned.leaseToken() + 1);
    assertThat(merchant.sent().getFirst().notificationId()).isEqualTo(abandoned.notificationId());
    assertThat(database.count("SELECT count(*) FROM notification_attempt")).isEqualTo(2);
  }

  @Test
  void cycleThatExceedsItsTransactionDeadlineRollsBackAndTheNextCycleDeliversOnce()
      throws SQLException {
    database.createAllocatedOrder(ORDER);
    Throwable failure = dispatchWhileLocked("notification_delivery");
    String afterFailure = statuses(ORDER);
    long leasedAfterFailure =
        database.count("SELECT count(*) FROM notification_delivery WHERE lease_token > 0");

    DispatchNotificationsUseCase.DispatchReport recovered = dispatcher().dispatchDue();

    assertThat(failure).isInstanceOf(QueryTimeoutException.class);
    assertThat(afterFailure).isEqualTo("1:PENDING:0,2:PENDING:0");
    assertThat(leasedAfterFailure).isZero();
    assertThat(recovered.sent()).isEqualTo(2);
    assertThat(merchant.sequences()).containsExactly(1L, 2L);
    assertThat(statuses(ORDER)).isEqualTo("1:DELIVERED:1,2:DELIVERED:1");
  }

  @Test
  void completionThatExceedsItsDeadlineIsRecoveredByLeaseExpiryAndResentWithItsIdentity()
      throws SQLException {
    database.createAllocatedOrder(ORDER);
    Throwable failure = dispatchWhileLocked("notification_attempt");
    String afterFailure = statuses(ORDER);
    long attemptsAfterFailure = database.count("SELECT count(*) FROM notification_attempt");
    int beforeExpiry = dispatcher().dispatchDue().sent();

    database.clock.advance(LEASE);
    DispatchNotificationsUseCase.DispatchReport recovered = dispatcher().dispatchDue();

    assertThat(failure).isInstanceOf(QueryTimeoutException.class);
    assertThat(afterFailure).isEqualTo("1:IN_FLIGHT:1,2:PENDING:0");
    assertThat(attemptsAfterFailure).isZero();
    assertThat(beforeExpiry).isZero();
    assertThat(recovered.sent()).isEqualTo(2);
    assertThat(merchant.sequences()).containsExactly(1L, 1L, 2L);
    assertThat(merchant.sent().get(1).notificationId())
        .isEqualTo(merchant.sent().getFirst().notificationId());
    assertThat(merchant.sent().get(1).leaseToken())
        .isEqualTo(merchant.sent().getFirst().leaseToken() + 1);
    assertThat(statuses(ORDER)).isEqualTo("1:DELIVERED:2,2:DELIVERED:1");
  }

  @Test
  void abandonedWorkAtTheAttemptLimitIsExhaustedNotResent() throws SQLException {
    database.createAllocatedOrder(ORDER);
    merchant = new ScriptedMerchant(delivery -> DeliveryResult.ofStatus(503));
    dispatcher().dispatchDue();
    database.clock.advance(Duration.ofMinutes(10));
    dispatcher().dispatchDue();
    database.clock.advance(Duration.ofMinutes(10));
    deliveries.claimNext(database.clock.instant(), LEASE, 3).orElseThrow();

    database.clock.advance(LEASE);
    DispatchNotificationsUseCase.DispatchReport report = dispatcher().dispatchDue();

    assertThat(report.stopped())
        .containsExactly(
            new StoppedNotification(firstNotification(), ORDER, DeliveryStatus.EXHAUSTED));
    assertThat(
            database.text(
                "SELECT status || ':' || attempts || ':' || last_failure FROM notification_delivery WHERE sequence = 1"))
        .isEqualTo("EXHAUSTED:3:LEASE_EXPIRED");
    assertThat(merchant.sent()).hasSize(2);
  }

  @Test
  void concurrentWorkersSendEveryNotificationOnceAndKeepPerOrderSequence() throws Exception {
    List<UUID> orders = new ArrayList<>();
    for (int index = 0; index < 6; index++) {
      UUID order = new UUID(3, index);
      database.createAllocatedOrder(order);
      orders.add(order);
    }
    List<Callable<Integer>> workers = new ArrayList<>();
    CyclicBarrier start = new CyclicBarrier(3);
    for (int worker = 0; worker < 3; worker++) {
      DispatchNotificationsUseCase dispatcher = dispatcher(20);
      workers.add(
          () -> {
            start.await(5, TimeUnit.SECONDS);
            int sent = 0;
            for (int round = 0; round < 4; round++) {
              sent += dispatcher.dispatchDue().sent();
            }
            return sent;
          });
    }

    int sent = 0;
    ExecutorService executor = Executors.newFixedThreadPool(3);
    try {
      List<Future<Integer>> results = new ArrayList<>();
      for (Callable<Integer> worker : workers) {
        results.add(executor.submit(worker));
      }
      for (Future<Integer> result : results) {
        sent += result.get(30, TimeUnit.SECONDS);
      }
    } finally {
      executor.shutdownNow();
    }

    Set<UUID> distinct = new HashSet<>();
    for (NotificationDelivery delivery : merchant.sent()) {
      distinct.add(delivery.notificationId());
    }
    assertThat(sent).isEqualTo(12);
    assertThat(distinct).hasSize(12);
    for (UUID order : orders) {
      assertThat(merchant.sequencesOf(order)).containsExactly(1L, 2L);
      assertThat(statuses(order)).isEqualTo("1:DELIVERED:1,2:DELIVERED:1");
    }
  }

  @Test
  void deliveryFailuresNeverTouchACommittedSettlement() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingestAndProcess(confirmation("confirmed"));
    String journalBefore = journal();
    merchant = new ScriptedMerchant(delivery -> DeliveryResult.ofStatus(500));

    for (int tick = 0; tick < 12; tick++) {
      dispatcher().dispatchDue();
      database.clock.advance(Duration.ofMinutes(10));
    }

    assertThat(
            database.text(
                "SELECT string_agg(status, ',' ORDER BY sequence) FROM notification_delivery WHERE pay_in_id = ?",
                ORDER))
        .isEqualTo("EXHAUSTED,PENDING,PENDING,PENDING");
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.SETTLED);
    assertThat(journal()).isEqualTo(journalBefore);
    assertThat(
            database.text(
                """
                SELECT sum(CASE p.side WHEN 'CREDIT' THEN p.amount ELSE -p.amount END)
                FROM ledger_posting p JOIN ledger_account a ON a.id = p.account_id
                WHERE a.account_type = 'MERCHANT_LIABILITY'
                """))
        .isEqualTo("100000000");
  }

  @Test
  void operatorRedriveOfAnExhaustedReceiptSettlesExactlyOnce() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(observation("stuck", CustodyEventType.TRANSFER_DETECTED, 3));
    database.execute(
        "UPDATE custody_event SET status = 'EXHAUSTED', attempts = 8, processed_at = received_at");
    ingestAndProcess(confirmation("confirmed"));
    PayInState blocked = database.queries.detail(ORDER).order().state();

    database.execute(
        "SELECT redrive_custody_event(id, 'incident-011') FROM custody_event WHERE event_id = 'stuck'");
    processEvents();
    database.execute(
        "SELECT redrive_custody_event(id, 'incident-012') FROM custody_event WHERE status = 'EXHAUSTED'");

    assertThat(blocked).isEqualTo(PayInState.CONFIRMED);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.SETTLED);
    assertThat(database.count("SELECT count(*) FROM journal_entry")).isEqualTo(1);
    assertThat(database.count("SELECT count(*) FROM custody_event_redrive")).isEqualTo(1);
  }

  private DispatchNotificationsUseCase dispatcher() {
    return dispatcher(20);
  }

  private DispatchNotificationsUseCase dispatcher(int batchSize) {
    return new DispatchNotificationsUseCase(
        deliveries, merchant, RETRIES, database.clock, bound -> bound / 2, batchSize, LEASE);
  }

  private static void ingestAndProcess(CustodyEvent event) {
    ingest(event);
    processEvents();
  }

  private static void ingest(CustodyEvent event) {
    if (database.clock.instant().isBefore(event.eventAt())) {
      database.clock.set(event.eventAt());
    }
    new IngestCustodyEventUseCase(
            database.custodyEvents(), database.assets, database.clock, "SIMULATED_CUSTODY")
        .ingest(event, (event.eventId() + "|body").getBytes(StandardCharsets.UTF_8));
  }

  private static void processEvents() {
    database.clock.advance(Duration.ofMillis(1));
    new ProcessCustodyEventsUseCase(database.eventWork(8), database.clock, 20, 8, UUID::randomUUID)
        .processDue();
  }

  private static CustodyEvent confirmation(String eventId) {
    return observation(eventId, CustodyEventType.CONFIRMATIONS_UPDATED, 12);
  }

  private static CustodyEvent observation(
      String eventId, CustodyEventType type, int confirmations) {
    Instant occurredAt = PostgreSqlCreationFixture.START.plusSeconds(60);
    return new CustodyEvent(
        eventId,
        type,
        TransferIdentity.evm("ETHEREUM", "0x" + "d".repeat(64), 0),
        ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
        ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(ORDER)),
        Optional.of("USDC"),
        Optional.empty(),
        MinorUnits.parse("100000000"),
        100,
        confirmations,
        occurredAt,
        occurredAt.plusSeconds(confirmations));
  }

  private static String journal() throws SQLException {
    return database.text(
        "SELECT string_agg(e.id || ':' || e.kind || ':' || e.amount, ',' ORDER BY e.id) FROM journal_entry e");
  }

  private static UUID firstNotification() throws SQLException {
    return UUID.fromString(
        database.text(
            "SELECT notification_id FROM notification_delivery WHERE pay_in_id = ? AND sequence = 1",
            ORDER));
  }

  private Throwable dispatchWhileLocked(String table) throws SQLException {
    try (Connection blocker = database.ownerConnection()) {
      blocker.setAutoCommit(false);
      try (Statement statement = blocker.createStatement()) {
        statement.execute("LOCK TABLE " + table + " IN ACCESS EXCLUSIVE MODE");
      }
      Throwable failure = catchThrowable(() -> dispatcher().dispatchDue());
      blocker.rollback();
      return failure;
    }
  }

  private static String statuses(UUID order) throws SQLException {
    return database.text(
        "SELECT string_agg(sequence || ':' || status || ':' || attempts, ',' ORDER BY sequence) FROM notification_delivery WHERE pay_in_id = ?",
        order);
  }

  private static final class ScriptedMerchant implements MerchantWebhookSender {

    private final List<NotificationDelivery> sent = Collections.synchronizedList(new ArrayList<>());
    private volatile Function<NotificationDelivery, DeliveryResult> responses;

    private ScriptedMerchant(Function<NotificationDelivery, DeliveryResult> responses) {
      this.responses = responses;
    }

    @Override
    public DeliveryResult send(NotificationDelivery delivery) {
      sent.add(delivery);
      return responses.apply(delivery);
    }

    private void respondWith(Function<NotificationDelivery, DeliveryResult> next) {
      responses = next;
    }

    private List<NotificationDelivery> sent() {
      return List.copyOf(sent);
    }

    private List<Long> sequences() {
      List<Long> sequences = new ArrayList<>();
      for (NotificationDelivery delivery : sent()) {
        sequences.add(delivery.sequence());
      }
      return sequences;
    }

    private List<Long> sequencesOf(UUID order) {
      List<Long> sequences = new ArrayList<>();
      for (NotificationDelivery delivery : sent()) {
        if (delivery.payInId().equals(order)) {
          sequences.add(delivery.sequence());
        }
      }
      return sequences;
    }
  }
}
