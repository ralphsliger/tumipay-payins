package com.tumipay.persistence.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.custodyevent.EventDisposition;
import com.tumipay.model.custodyevent.EventLease;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.AddressAllocation;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.query.PayInDetails;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.adapter.JpaCustodyEventWork;
import com.tumipay.persistence.fixture.PostgreSqlCreationFixture;
import com.tumipay.persistence.fixture.PostgreSqlIntegrationTest;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import com.tumipay.usecase.processcustodyevents.ProcessCustodyEventsUseCase;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;

@PostgreSqlIntegrationTest
class CustodyEventIntegrationTest {

  private static final UUID ORDER = new UUID(0, 1);
  private static final Instant OCCURRED_AT = PostgreSqlCreationFixture.START.plusSeconds(60);
  private static final Instant FIRST_SEEN = OCCURRED_AT.plusSeconds(30);
  private static final Instant LATER = OCCURRED_AT.plusSeconds(90);
  private static final String SOURCE = "0x" + "1".repeat(40);
  private static PostgreSqlCreationFixture database;

  private IngestCustodyEventUseCase ingestCustodyEventUseCase;
  private ProcessCustodyEventsUseCase processCustodyEventsUseCase;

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
    ingestCustodyEventUseCase =
        new IngestCustodyEventUseCase(
            database.custodyEvents(), database.assets, database.clock, "SIMULATED_CUSTODY");
    processCustodyEventsUseCase =
        new ProcessCustodyEventsUseCase(
            database.eventWork(8), database.clock, 20, 8, UUID::randomUUID);
  }

  @Test
  void resolvesOnlyActiveDeploymentsOfTheObservedNetwork() throws SQLException {
    database.execute(
        "UPDATE asset_network SET active = FALSE WHERE network_code = 'POLYGON' AND asset_code = 'USDT'");

    List<AssetDeployment> ethereum = database.assets.findActiveDeployments("ETHEREUM");
    List<AssetDeployment> polygon = database.assets.findActiveDeployments("POLYGON");
    List<AssetDeployment> unknown = database.assets.findActiveDeployments("SOLANA");

    assertThat(ethereum).extracting(AssetDeployment::assetCode).containsExactly("USDC", "USDT");
    assertThat(polygon).extracting(AssetDeployment::assetCode).containsExactly("USDC");
    assertThat(unknown).isEmpty();
  }

  @Test
  void detectionThenThresholdConfirmationSettlesWithHistoryNotificationsAndJournal()
      throws SQLException {
    database.createAllocatedOrder(ORDER);

    ingest(event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    processDue();
    PayInDetails detected = database.queries.detail(ORDER);
    ingest(event("confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    processDue();
    PayInDetails confirmed = database.queries.detail(ORDER);

    assertThat(detected.order().state()).isEqualTo(PayInState.DETECTED);
    assertThat(confirmed.order().state()).isEqualTo(PayInState.SETTLED);
    assertThat(confirmed.transfers().items())
        .singleElement()
        .satisfies(transfer -> assertThat(transfer.transfer().confirmations()).isEqualTo(12));
    assertThat(confirmed.stateHistory().items())
        .extracting(transition -> transition.state())
        .containsExactly(
            PayInState.CREATED,
            PayInState.AWAITING_PAYMENT,
            PayInState.DETECTED,
            PayInState.CONFIRMED,
            PayInState.SETTLED);
    assertThat(
            database.count("SELECT count(*) FROM outbox_notification WHERE pay_in_id = ?", ORDER))
        .isEqualTo(5);
    assertThat(database.count("SELECT count(*) FROM journal_entry WHERE pay_in_id = ?", ORDER))
        .isEqualTo(1);
    assertThat(statuses()).containsExactly("PROCESSED:APPLIED", "PROCESSED:APPLIED");
  }

  @Test
  void committedFoldIsLoggedWithTheOrderAndTransferIdentity() throws SQLException {
    database.createAllocatedOrder(ORDER);
    CustodyReceipt receipt =
        ingest(event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    Logger logger = (Logger) LoggerFactory.getLogger(JpaCustodyEventWork.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      processDue();
    } finally {
      logger.detachAppender(appender);
    }

    assertThat(appender.list).hasSize(1);
    Map<String, Object> fields = new HashMap<>();
    for (KeyValuePair pair : appender.list.get(0).getKeyValuePairs()) {
      fields.put(pair.key, pair.value);
    }
    assertThat(fields)
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "receipt_id",
                receipt.receiptId(),
                "pay_in_id",
                ORDER,
                "network_code",
                "ETHEREUM",
                "tx_hash",
                "0x" + "a".repeat(64),
                "log_index",
                0,
                "disposition",
                EventDisposition.APPLIED,
                "state",
                PayInState.DETECTED));
  }

  @Test
  void identicalRedeliveryReusesTheOriginalReceipt() throws SQLException {
    database.createAllocatedOrder(ORDER);
    CustodyEvent detection = event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN);

    CustodyReceipt first = ingest(detection);
    database.clock.advance(Duration.ofSeconds(5));
    CustodyReceipt second = ingest(detection);

    assertThat(first.outcome()).isEqualTo(CustodyReceipt.Outcome.ACCEPTED);
    assertThat(second.outcome()).isEqualTo(CustodyReceipt.Outcome.REPLAYED);
    assertThat(second.receiptId()).isEqualTo(first.receiptId());
    assertThat(second.acceptedAt()).isEqualTo(first.acceptedAt());
    assertThat(database.count("SELECT count(*) FROM custody_event")).isEqualTo(1);
  }

  @Test
  void concurrentIdenticalDeliveriesStoreOneReceipt() throws Exception {
    database.createAllocatedOrder(ORDER);
    CustodyEvent detection = event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN);
    database.clock.set(FIRST_SEEN);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(4);
    try {
      List<Future<CustodyReceipt>> deliveries = new ArrayList<>();
      for (int delivery = 0; delivery < 4; delivery++) {
        Callable<CustodyReceipt> task =
            () -> {
              if (!start.await(5, TimeUnit.SECONDS)) {
                throw new TimeoutException("start was not released");
              }
              return ingest(detection);
            };
        deliveries.add(executor.submit(task));
      }
      start.countDown();
      List<UUID> receipts = new ArrayList<>();
      for (Future<CustodyReceipt> delivery : deliveries) {
        receipts.add(delivery.get(20, TimeUnit.SECONDS).receiptId());
      }

      assertThat(receipts).containsOnly(receipts.getFirst());
      assertThat(database.count("SELECT count(*) FROM custody_event")).isEqualTo(1);
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void conflictStoresNormalizedClaimedFactsAndKeepsTheOwnerUncredited() throws SQLException {
    UUID claimedOrder = new UUID(0, 2);
    database.createAllocatedOrder(ORDER);
    database.createAllocatedOrder(claimedOrder);
    CustodyEvent detection = event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN);
    ingest(detection);
    processDue();
    CustodyEvent claimed =
        new CustodyEvent(
            detection.eventId(),
            CustodyEventType.CONFIRMATIONS_UPDATED,
            detection.identity(),
            detection.source(),
            ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(claimedOrder)),
            Optional.of("USDC"),
            Optional.empty(),
            MinorUnits.parse("250000000"),
            101,
            12,
            OCCURRED_AT.plusSeconds(5),
            LATER);

    ingestCustodyEventUseCase.ingest(claimed, "claimed bytes".getBytes(StandardCharsets.UTF_8));
    ingest(event("confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    processDue();

    assertThat(
            database.text(
                """
                SELECT claimed_event_type || '|' || claimed_destination || '|' || claimed_amount
                    || '|' || claimed_block_number || '|' || (claimed_deployment_id IS NOT NULL)
                FROM custody_event_conflict
                """))
        .isEqualTo(
            "CONFIRMATIONS_UPDATED|"
                + PostgreSqlCreationFixture.addressOf(claimedOrder)
                + "|250000000|101|true");
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.ON_HOLD);
    assertThat(database.count("SELECT count(*) FROM journal_entry")).isZero();
  }

  @Test
  void changedBytesForTheSameEventIdentifierRecordConflictAndHoldTheOwner() throws SQLException {
    database.createAllocatedOrder(ORDER);
    CustodyEvent detection = event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN);
    CustodyReceipt original = ingest(detection);
    processDue();

    CustodyReceipt conflict =
        ingestCustodyEventUseCase.ingest(
            detection, "changed bytes".getBytes(StandardCharsets.UTF_8));
    CustodyReceipt repeated =
        ingestCustodyEventUseCase.ingest(
            detection, "changed bytes".getBytes(StandardCharsets.UTF_8));
    processDue();

    assertThat(conflict.outcome()).isEqualTo(CustodyReceipt.Outcome.CONFLICT);
    assertThat(conflict.receiptId()).isEqualTo(original.receiptId());
    assertThat(repeated.outcome()).isEqualTo(CustodyReceipt.Outcome.CONFLICT);
    assertThat(database.count("SELECT count(*) FROM custody_event_conflict")).isEqualTo(1);
    assertThat(database.text("SELECT conflicting::text FROM transfer_guard")).isEqualTo("true");
    assertThat(database.queries.detail(ORDER).order().holdReasons())
        .extracting(Enum::name)
        .containsExactly("CONFLICTING_TRANSFER_FACTS");
  }

  @Test
  void repeatingARecordedConflictLeavesTheProcessedReceiptUntouched() throws SQLException {
    database.createAllocatedOrder(ORDER);
    CustodyEvent detection = event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN);
    CustodyReceipt original = ingest(detection);
    ingestCustodyEventUseCase.ingest(detection, "changed bytes".getBytes(StandardCharsets.UTF_8));
    processDue();
    String processed =
        database.text(
            "SELECT status || '|' || attempts FROM custody_event WHERE id = ?",
            original.receiptId());

    ingestCustodyEventUseCase.ingest(detection, "changed bytes".getBytes(StandardCharsets.UTF_8));

    assertThat(processed).startsWith("PROCESSED|");
    assertThat(
            database.text(
                "SELECT status || '|' || attempts FROM custody_event WHERE id = ?",
                original.receiptId()))
        .isEqualTo(processed);
  }

  @Test
  void conflictAfterConfirmationHoldsTheConfirmedOrder() throws SQLException {
    database.createAllocatedOrder(ORDER);
    CustodyEvent detection = event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN);
    ingest(detection);
    ingest(event("confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    processDue();

    ingestCustodyEventUseCase.ingest(detection, "changed bytes".getBytes(StandardCharsets.UTF_8));
    processDue();

    PayInDetails details = database.queries.detail(ORDER);
    assertThat(details.order().state()).isEqualTo(PayInState.ON_HOLD);
    assertThat(details.order().holdReasons())
        .extracting(Enum::name)
        .containsExactly("CONFLICTING_TRANSFER_FACTS");
    assertThat(details.stateHistory().items())
        .extracting(transition -> transition.state())
        .containsSubsequence(PayInState.CONFIRMED, PayInState.ON_HOLD);
  }

  @Test
  void differentEventIdentifiersForOneTransferProjectASingleTransfer() throws SQLException {
    database.createAllocatedOrder(ORDER);

    ingest(event("first-id", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    ingest(event("second-id", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    processDue();

    assertThat(database.count("SELECT count(*) FROM transfer")).isEqualTo(1);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.DETECTED);
  }

  @Test
  void confirmationsBeforeOlderDetectionDoNotRegress() throws SQLException {
    database.createAllocatedOrder(ORDER);

    ingest(event("confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    processDue();
    ingest(event("detected", CustodyEventType.TRANSFER_DETECTED, 1, FIRST_SEEN));
    processDue();

    PayInDetails details = database.queries.detail(ORDER);
    assertThat(details.order().state()).isEqualTo(PayInState.SETTLED);
    assertThat(details.transfers().items().getFirst().transfer().confirmations()).isEqualTo(12);
    assertThat(details.order().holdReasons()).isEmpty();
  }

  @Test
  void uncreditedReorganizationReturnsOrderToAwaitingPayment() throws SQLException {
    database.createAllocatedOrder(ORDER);

    ingest(event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    processDue();
    ingest(event("reorged", CustodyEventType.TRANSFER_REORGED, 3, LATER));
    processDue();

    PayInDetails details = database.queries.detail(ORDER);
    assertThat(details.order().state()).isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(details.order().candidate()).isEmpty();
    assertThat(details.transfers().items().getFirst().transfer().isReorganized()).isTrue();
  }

  @Test
  void reorganizedUnsettledOrderExpiresWhenDue() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    processDue();
    ingest(event("reorged", CustodyEventType.TRANSFER_REORGED, 3, LATER));
    processDue();

    expireAtDeadline();

    assertThat(database.queries.detail(ORDER).stateHistory().items())
        .extracting(transition -> transition.state())
        .containsExactly(
            PayInState.CREATED,
            PayInState.AWAITING_PAYMENT,
            PayInState.DETECTED,
            PayInState.AWAITING_PAYMENT,
            PayInState.EXPIRED);
  }

  @Test
  void onTimeDetectedPaymentIsNotExpiredAtTheDeadline() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    processDue();

    expireAtDeadline();

    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.DETECTED);
  }

  @Test
  void reorganizationAcceptedBeforeProcessingBlocksLaterConfirmation() throws SQLException {
    database.createAllocatedOrder(ORDER);

    ingest(event("reorged", CustodyEventType.TRANSFER_REORGED, 0, FIRST_SEEN));
    ingest(event("confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 64, LATER));
    processDue();

    assertThat(database.queries.detail(ORDER).order().state())
        .isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(database.text("SELECT reorganized::text FROM transfer")).isEqualTo("true");
  }

  @Test
  void underpaymentOverpaymentAndLateArrivalAreHeld() throws SQLException {
    UUID underpaid = new UUID(0, 11);
    UUID overpaid = new UUID(0, 12);
    UUID late = new UUID(0, 13);
    database.createAllocatedOrder(underpaid);
    database.createAllocatedOrder(overpaid);
    database.createAllocatedOrder(late);
    database.clock.set(PostgreSqlCreationFixture.START.plusSeconds(1900));

    ingest(observation(underpaid, "under", "99999999", OCCURRED_AT, 1));
    ingest(observation(overpaid, "over", "100000001", OCCURRED_AT, 2));
    ingest(
        observation(
            late, "late", "100000000", PostgreSqlCreationFixture.START.plusSeconds(1800), 3));
    processDue();

    assertThat(reasonsOf(underpaid)).containsExactly("UNDERPAYMENT");
    assertThat(reasonsOf(overpaid)).containsExactly("OVERPAYMENT");
    assertThat(reasonsOf(late)).containsExactly("LATE_PAYMENT");
  }

  @Test
  void secondTransferToTheSameAddressHoldsWithoutAggregation() throws SQLException {
    database.createAllocatedOrder(ORDER);

    ingest(event("first", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    processDue();
    ingest(
        new CustodyEvent(
            "second",
            CustodyEventType.TRANSFER_DETECTED,
            TransferIdentity.evm("ETHEREUM", "0x" + "b".repeat(64), 1),
            ChainAddress.evm("ETHEREUM", SOURCE),
            ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(ORDER)),
            Optional.of("USDC"),
            Optional.empty(),
            MinorUnits.parse("100000000"),
            101,
            12,
            OCCURRED_AT,
            LATER));
    processDue();

    assertThat(reasonsOf(ORDER)).containsExactly("MULTIPLE_TRANSFERS");
    assertThat(database.count("SELECT count(*) FROM transfer")).isEqualTo(2);
  }

  @Test
  void expiredOrderStillRecordsOnTimeTransferAccepted() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event("confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    expireAtDeadline();

    processDue();

    assertThat(database.queries.detail(ORDER).stateHistory().items())
        .extracting(transition -> transition.state())
        .containsSubsequence(PayInState.EXPIRED, PayInState.CONFIRMED);
  }

  @Test
  void unknownAddressRetriesThenQuarantinesAndAttachmentWakesItUp() throws SQLException {
    database
        .creator((id, merchant, deployment) -> new AddressAllocation.RetryableFailure(), ORDER, 30)
        .execute(database.details("order-" + ORDER, OptionalInt.empty()), "key-" + ORDER);
    ingest(event("early", CustodyEventType.CONFIRMATIONS_UPDATED, 12, FIRST_SEEN));
    ProcessCustodyEventsUseCase twoAttempts =
        new ProcessCustodyEventsUseCase(
            database.eventWork(2), database.clock, 20, 2, UUID::randomUUID);

    twoAttempts.processDue();
    String retrying = statuses().getFirst();
    database.clock.advance(Duration.ofSeconds(2));
    twoAttempts.processDue();
    String quarantined = statuses().getFirst();
    database.clock.advance(Duration.ofMinutes(5));
    database.createAllocatedOrder(ORDER);
    processDue();

    assertThat(retrying).isEqualTo("PENDING:AWAITING_ADDRESS");
    assertThat(quarantined).isEqualTo("QUARANTINED:UNKNOWN_ADDRESS");
    assertThat(statuses()).containsExactly("PROCESSED:APPLIED");
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.SETTLED);
  }

  @Test
  void unregisteredNetworkIsAcceptedThenQuarantined() throws SQLException {
    ingest(
        new CustodyEvent(
            "solana",
            CustodyEventType.TRANSFER_DETECTED,
            TransferIdentity.evm("SOLANA", "0x" + "c".repeat(64), 0),
            ChainAddress.evm("SOLANA", SOURCE),
            ChainAddress.evm("SOLANA", "0x" + "2".repeat(40)),
            Optional.of("USDC"),
            Optional.empty(),
            MinorUnits.parse("100000000"),
            100,
            1,
            OCCURRED_AT,
            FIRST_SEEN));

    processDue();

    assertThat(statuses()).containsExactly("QUARANTINED:INVALID_DEPLOYMENT");
    assertThat(database.count("SELECT count(*) FROM transfer_guard")).isZero();
  }

  @Test
  void unknownTokenOnTheOrderNetworkHoldsTheOrder() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(
        new CustodyEvent(
            "unknown-token",
            CustodyEventType.TRANSFER_DETECTED,
            TransferIdentity.evm("ETHEREUM", "0x" + "d".repeat(64), 0),
            ChainAddress.evm("ETHEREUM", SOURCE),
            ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(ORDER)),
            Optional.empty(),
            Optional.of(ChainAddress.evm("ETHEREUM", "0x" + "9".repeat(40))),
            MinorUnits.parse("100000000"),
            100,
            12,
            OCCURRED_AT,
            FIRST_SEEN));

    processDue();

    assertThat(statuses()).containsExactly("QUARANTINED:INVALID_DEPLOYMENT");
    assertThat(reasonsOf(ORDER)).containsExactly("INVALID_ASSET_NETWORK");
  }

  @Test
  void staleLeaseCannotCommitAfterAnotherWorkerReclaims() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event("confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    JpaCustodyEventWork work = database.eventWork(8);
    EventLease stale = work.claimDue(1).getFirst();
    database.clock.advance(Duration.ofSeconds(31));
    EventLease current = work.claimDue(1).getFirst();

    work.fold(stale, fold -> processCustodyEventsUseCase.decide(fold));
    PayInState afterStale = database.queries.detail(ORDER).order().state();
    work.fold(current, fold -> processCustodyEventsUseCase.decide(fold));

    assertThat(current.attempts()).isEqualTo(2);
    assertThat(afterStale).isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.SETTLED);
  }

  @Test
  void abandonedFinalAttemptBecomesExhaustedAndKeepsItsWork() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event("confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    JpaCustodyEventWork work = database.eventWork(1);
    work.claimDue(1);
    database.clock.advance(Duration.ofSeconds(31));

    int exhausted = work.exhaustAbandoned();

    assertThat(exhausted).isEqualTo(1);
    assertThat(statuses()).containsExactly("EXHAUSTED:null");
    assertThat(database.text("SELECT last_failure FROM custody_event")).isEqualTo("LEASE_EXPIRED");
  }

  @Test
  void runtimeRoleCannotRewriteOrDeleteAcceptedEvidence() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event("detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));

    assertThatThrownBy(() -> database.executeAsRuntime("UPDATE custody_event SET body = '\\x00'"))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("55000");
    assertThatThrownBy(() -> database.executeAsRuntime("DELETE FROM custody_event"))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("42501");
    assertThatThrownBy(
            () -> database.executeAsRuntime("UPDATE transfer_guard SET amount = amount + 1"))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("55000");
  }

  private void expireAtDeadline() {
    database.clock.set(PostgreSqlCreationFixture.START.plusSeconds(1800));
    database.store.expireUnpaid(ORDER, order -> order.expire(database.clock.instant()));
  }

  private void processDue() {
    database.clock.advance(Duration.ofMillis(1));
    processCustodyEventsUseCase.processDue();
  }

  private CustodyReceipt ingest(CustodyEvent event) {
    if (database.clock.instant().isBefore(event.eventAt())) {
      database.clock.set(event.eventAt());
    }
    return ingestCustodyEventUseCase.ingest(event, bodyOf(event));
  }

  private static byte[] bodyOf(CustodyEvent event) {
    return String.join(
            "|",
            event.eventId(),
            event.type().name(),
            event.identity().toString(),
            event.destination().value(),
            event.amount().asString(),
            Integer.toString(event.confirmations()),
            event.occurredAt().toString(),
            event.eventAt().toString())
        .getBytes(StandardCharsets.UTF_8);
  }

  private static CustodyEvent event(
      String eventId, CustodyEventType type, int confirmations, Instant eventAt) {
    return new CustodyEvent(
        eventId,
        type,
        TransferIdentity.evm("ETHEREUM", "0x" + "a".repeat(64), 0),
        ChainAddress.evm("ETHEREUM", SOURCE),
        ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(ORDER)),
        Optional.of("USDC"),
        Optional.empty(),
        MinorUnits.parse("100000000"),
        100,
        confirmations,
        OCCURRED_AT,
        eventAt);
  }

  private static CustodyEvent observation(
      UUID order, String eventId, String amount, Instant occurredAt, int logIndex) {
    return new CustodyEvent(
        eventId,
        CustodyEventType.CONFIRMATIONS_UPDATED,
        TransferIdentity.evm("ETHEREUM", "0x" + "e".repeat(64), logIndex),
        ChainAddress.evm("ETHEREUM", SOURCE),
        ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(order)),
        Optional.of("USDC"),
        Optional.empty(),
        MinorUnits.parse(amount),
        100,
        12,
        occurredAt,
        occurredAt.plusSeconds(30));
  }

  private static List<String> reasonsOf(UUID order) {
    return database.queries.detail(order).order().holdReasons().stream().map(Enum::name).toList();
  }

  private static List<String> statuses() throws SQLException {
    String joined =
        database.text(
            "SELECT string_agg(status || ':' || coalesce(disposition, 'null'), ',' ORDER BY received_at, event_id) FROM custody_event");
    return List.of(joined.split(","));
  }
}
