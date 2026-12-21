package com.tumipay.persistence.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.HoldReason;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.query.PayInDetails;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.fixture.PostgreSqlCreationFixture;
import com.tumipay.persistence.fixture.PostgreSqlIntegrationTest;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import com.tumipay.usecase.processcustodyevents.ProcessCustodyEventsUseCase;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@PostgreSqlIntegrationTest
class SettlementIntegrationTest {

  private static final UUID ORDER = new UUID(0, 101);
  private static final int RACE_ROUNDS = 5;
  private static final Instant OCCURRED_AT = PostgreSqlCreationFixture.START.plusSeconds(60);
  private static final Instant FIRST_SEEN = OCCURRED_AT.plusSeconds(30);
  private static final Instant LATER = OCCURRED_AT.plusSeconds(90);
  private static final Instant LATEST = OCCURRED_AT.plusSeconds(120);
  private static final String AMOUNT = "100000000";
  private static PostgreSqlCreationFixture database;
  private IngestCustodyEventUseCase ingestCustodyEventUseCase;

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
  }

  @Test
  void thresholdConfirmationPostsOneBalancedSettlementLinkedToTheOrder() throws SQLException {
    database.createAllocatedOrder(ORDER);

    ingest(event(ORDER, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, FIRST_SEEN));
    processDue(worker(20));

    PayInDetails details = database.queries.detail(ORDER);
    assertThat(details.order().state()).isEqualTo(PayInState.SETTLED);
    String entry = database.text("SELECT id FROM journal_entry WHERE pay_in_id = ?", ORDER);
    assertThat(database.text("SELECT settlement_entry_id FROM pay_in WHERE id = ?", ORDER))
        .isEqualTo(entry);
    assertThat(
            database.text(
                """
                SELECT string_agg(a.account_type || ':' || p.side || ':' || p.amount, ','
                    ORDER BY p.side)
                FROM ledger_posting p JOIN ledger_account a ON a.id = p.account_id
                WHERE p.entry_id = ?::uuid
                """,
                entry))
        .isEqualTo("MERCHANT_LIABILITY:CREDIT:100000000,CUSTODY_ASSET:DEBIT:100000000");
    assertThat(
            database.text(
                "SELECT string_agg(financial_effect, ',' ORDER BY sequence) FROM state_history WHERE pay_in_id = ?",
                ORDER))
        .isEqualTo("NONE,NONE,NONE,SETTLEMENT");
    assertThat(liabilityNet()).isEqualTo(AMOUNT);
  }

  @Test
  void insufficientConfirmationsNeverSettle() throws SQLException {
    database.createAllocatedOrder(ORDER);

    ingest(event(ORDER, "detected", CustodyEventType.TRANSFER_DETECTED, 11, FIRST_SEEN));
    processDue(worker(20));

    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.DETECTED);
    assertThat(journalCount()).isZero();
    assertThat(liabilityNet()).isEqualTo("0");
  }

  @Test
  void laterObservationsOfASettledTransferPostNothingMore() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event(ORDER, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, FIRST_SEEN));
    processDue(worker(20));
    long history = historyCount();

    ingest(event(ORDER, "more", CustodyEventType.CONFIRMATIONS_UPDATED, 40, LATER));
    ingest(event(ORDER, "old", CustodyEventType.TRANSFER_DETECTED, 1, OCCURRED_AT.plusSeconds(10)));
    processDue(worker(20));

    assertThat(journalCount()).isEqualTo(1);
    assertThat(historyCount()).isEqualTo(history);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.SETTLED);
  }

  @Test
  void confirmationsSharingOneEventAtKeepTheHighestCountAndSettleOnce() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event(ORDER, "detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    processDue(worker(20));

    ingest(event(ORDER, "thirteen", CustodyEventType.CONFIRMATIONS_UPDATED, 13, LATER));
    ingest(event(ORDER, "twelve", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    ingest(event(ORDER, "eleven", CustodyEventType.CONFIRMATIONS_UPDATED, 11, LATER));
    processDue(worker(20));

    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.SETTLED);
    assertThat(transferProgress(ORDER)).isEqualTo("13:false");
    assertThat(journalCount()).isEqualTo(1);
    assertThat(liabilityNet()).isEqualTo(AMOUNT);
  }

  @Test
  void pendingReceiptForTheAddressDefersSettlementUntilItIsFolded() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event(ORDER, "detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    ingest(event(ORDER, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));

    processDue(worker(1));
    long afterFirstFold = journalCount();
    processDue(worker(1));

    assertThat(afterFirstFold).isZero();
    assertThat(journalCount()).isEqualTo(1);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.SETTLED);
  }

  @Test
  void exhaustedReceiptForTheAddressBlocksSettlement() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event(ORDER, "stuck", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    database.execute(
        "UPDATE custody_event SET status = 'EXHAUSTED', attempts = 8, processed_at = received_at");

    ingest(event(ORDER, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    processDue(worker(20));

    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.CONFIRMED);
    assertThat(journalCount()).isZero();
  }

  @Test
  void reorganizationBeforeSettlementBlocksCredit() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event(ORDER, "detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    processDue(worker(20));

    ingest(event(ORDER, "reorged", CustodyEventType.TRANSFER_REORGED, 3, LATER));
    ingest(event(ORDER, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATEST));
    processDue(worker(20));

    assertThat(database.queries.detail(ORDER).order().state())
        .isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(journalCount()).isZero();
  }

  @Test
  void reorganizationAfterSettlementAppendsOneExactReversal() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event(ORDER, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, FIRST_SEEN));
    processDue(worker(20));

    ingest(event(ORDER, "reorged", CustodyEventType.TRANSFER_REORGED, 12, LATER));
    ingest(event(ORDER, "reorged-again", CustodyEventType.TRANSFER_REORGED, 12, LATEST));
    processDue(worker(20));

    PayInDetails details = database.queries.detail(ORDER);
    assertThat(details.order().state()).isEqualTo(PayInState.ON_HOLD);
    assertThat(details.order().holdReasons()).containsExactly(HoldReason.REORGANIZED);
    assertThat(database.text("SELECT string_agg(kind, ',' ORDER BY kind DESC) FROM journal_entry"))
        .isEqualTo("SETTLEMENT,REVERSAL");
    assertThat(
            database.count(
                """
                SELECT count(*) FROM journal_entry r JOIN journal_entry s ON s.id = r.reverses_entry_id
                JOIN pay_in o ON o.reversal_entry_id = r.id AND o.settlement_entry_id = s.id
                """))
        .isEqualTo(1);
    assertThat(liabilityNet()).isEqualTo("0");
  }

  @Test
  void conflictAfterSettlementHoldsTheOrderWithoutReversingTheCredit() throws SQLException {
    UUID claimed = new UUID(0, 102);
    database.createAllocatedOrder(ORDER);
    database.createAllocatedOrder(claimed);
    CustodyEvent confirmation =
        event(ORDER, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, FIRST_SEEN);
    ingest(confirmation);
    processDue(worker(20));

    ingestCustodyEventUseCase.ingest(
        claimingDestinationOf(confirmation, claimed), body("changed bytes"));
    processDue(worker(20));

    PayInDetails details = database.queries.detail(ORDER);
    assertThat(details.order().state()).isEqualTo(PayInState.ON_HOLD);
    assertThat(details.order().holdReasons())
        .containsExactly(HoldReason.CONFLICTING_TRANSFER_FACTS);
    assertThat(database.text("SELECT string_agg(kind, ',') FROM journal_entry"))
        .isEqualTo("SETTLEMENT");
    assertThat(
            database.text("SELECT settlement_entry_id IS NOT NULL FROM pay_in WHERE id = ?", ORDER))
        .isEqualTo("true");
    assertThat(liabilityNet()).isEqualTo(AMOUNT);
    assertThat(database.queries.detail(claimed).order().state())
        .isEqualTo(PayInState.AWAITING_PAYMENT);
  }

  @Test
  void conflictClaimingAnotherOrderAddressNeitherCreditsNorBlocksThatOrder() throws SQLException {
    UUID claimed = new UUID(0, 103);
    database.createAllocatedOrder(ORDER);
    database.createAllocatedOrder(claimed);
    CustodyEvent detection =
        event(ORDER, "detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN);
    ingest(detection);
    processDue(worker(20));
    ingestCustodyEventUseCase.ingest(
        claimingDestinationOf(detection, claimed), body("changed bytes"));
    processDue(worker(20));
    long creditsAfterConflict = journalCount();

    ingest(event(ORDER, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    ingest(event(claimed, "own", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
    processDue(worker(20));

    assertThat(creditsAfterConflict).isZero();
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.ON_HOLD);
    assertThat(journalCount(ORDER)).isZero();
    assertThat(database.queries.detail(claimed).order().state()).isEqualTo(PayInState.SETTLED);
    assertThat(journalCount(claimed)).isEqualTo(1);
    assertThat(
            database.text(
                "SELECT transaction_hash FROM journal_entry WHERE pay_in_id = ?", claimed))
        .isEqualTo(
            event(claimed, "own", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER)
                .identity()
                .transactionHash());
  }

  @Test
  void failureAfterPostingRollsBackTheWholeSettlement() throws SQLException {
    database.createAllocatedOrder(ORDER);
    ingest(event(ORDER, "detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
    processDue(worker(20));
    database.execute(
        """
        CREATE FUNCTION reject_settlement_notification() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
            IF EXISTS (SELECT 1 FROM state_history WHERE id = NEW.history_id AND state = 'SETTLED')
            THEN RAISE EXCEPTION 'synthetic outbox failure';
            END IF;
            RETURN NEW;
        END;
        $$
        """);
    database.execute(
        """
        CREATE TRIGGER synthetic_outbox_failure BEFORE INSERT ON outbox_notification
            FOR EACH ROW EXECUTE FUNCTION reject_settlement_notification()
        """);
    try {
      ingest(event(ORDER, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
      processDue(worker(20));

      assertThat(journalCount()).isZero();
      assertThat(database.count("SELECT count(*) FROM ledger_posting")).isZero();
      assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.DETECTED);
      assertThat(database.text("SELECT confirmations FROM transfer")).isEqualTo("3");
      assertThat(
              database.text(
                  "SELECT status || ':' || last_failure FROM custody_event WHERE event_id LIKE 'confirmed-%'"))
          .isEqualTo("PENDING:STORAGE_UNAVAILABLE");
    } finally {
      database.execute("DROP TRIGGER synthetic_outbox_failure ON outbox_notification");
      database.execute("DROP FUNCTION reject_settlement_notification()");
    }

    database.clock.advance(Duration.ofSeconds(2));
    processDue(worker(20));

    assertThat(journalCount()).isEqualTo(1);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.SETTLED);
  }

  @Test
  void concurrentWorkersSettleOnceAcrossIndependentTransactions() throws Exception {
    for (int round = 0; round < RACE_ROUNDS; round++) {
      UUID order = new UUID(1, round);
      database.clock.set(PostgreSqlCreationFixture.START);
      database.createAllocatedOrder(order);
      ingest(event(order, "detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
      processDue(worker(20));
      ingest(event(order, "twelve", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
      ingest(event(order, "thirteen", CustodyEventType.CONFIRMATIONS_UPDATED, 13, LATEST));
      database.clock.advance(Duration.ofMillis(1));

      race(() -> worker(1).processDue(), () -> worker(1).processDue());

      assertThat(database.queries.detail(order).order().state()).isEqualTo(PayInState.SETTLED);
      assertThat(journalCount(order)).isEqualTo(1);
    }
  }

  @Test
  void concurrentWorkersFoldingConfirmationsSharingOneEventAtSettleOnce() throws Exception {
    for (int round = 0; round < RACE_ROUNDS; round++) {
      UUID order = new UUID(6, round);
      database.clock.set(PostgreSqlCreationFixture.START);
      database.createAllocatedOrder(order);
      ingest(event(order, "detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
      processDue(worker(20));
      ingest(event(order, "twelve", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
      ingest(event(order, "thirteen", CustodyEventType.CONFIRMATIONS_UPDATED, 13, LATER));
      database.clock.advance(Duration.ofMillis(1));

      race(() -> worker(1).processDue(), () -> worker(1).processDue());

      assertThat(database.queries.detail(order).order().state()).isEqualTo(PayInState.SETTLED);
      assertThat(transferProgress(order)).isEqualTo("13:false");
      assertThat(journalCount(order)).isEqualTo(1);
    }
  }

  @Test
  void concurrentReorganizationsReverseOnce() throws Exception {
    for (int round = 0; round < RACE_ROUNDS; round++) {
      UUID order = new UUID(2, round);
      database.clock.set(PostgreSqlCreationFixture.START);
      database.createAllocatedOrder(order);
      ingest(event(order, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, FIRST_SEEN));
      processDue(worker(20));
      ingest(event(order, "reorg-one", CustodyEventType.TRANSFER_REORGED, 12, LATER));
      ingest(event(order, "reorg-two", CustodyEventType.TRANSFER_REORGED, 12, LATEST));
      database.clock.advance(Duration.ofMillis(1));

      race(() -> worker(1).processDue(), () -> worker(1).processDue());

      assertThat(journalCount(order)).isEqualTo(2);
      assertThat(
              database.count(
                  "SELECT count(*) FROM journal_entry WHERE pay_in_id = ? AND kind = 'REVERSAL'",
                  order))
          .isEqualTo(1);
      assertThat(database.queries.detail(order).order().state()).isEqualTo(PayInState.ON_HOLD);
    }
  }

  @Test
  void settlementRacingReorganizationIngestionNeverLeavesUncompensatedCredit() throws Exception {
    for (int round = 0; round < RACE_ROUNDS; round++) {
      UUID order = new UUID(3, round);
      database.clock.set(PostgreSqlCreationFixture.START);
      database.createAllocatedOrder(order);
      ingest(event(order, "detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
      processDue(worker(20));
      ingest(event(order, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
      database.clock.set(LATEST);

      byte[] raceBody = body("reorged-" + round);
      race(
          () -> worker(20).processDue(),
          () ->
              ingestCustodyEventUseCase
                  .ingest(
                      event(order, "reorged", CustodyEventType.TRANSFER_REORGED, 12, LATEST),
                      raceBody)
                  .receiptId());
      processDue(worker(20));

      long entries = journalCount(order);
      assertThat(entries).isIn(0L, 2L);
      assertThat(database.queries.detail(order).order().state()).isNotEqualTo(PayInState.SETTLED);
      assertThat(liabilityNet(order)).isEqualTo("0");
    }
  }

  @Test
  void settlementRacingNewObservationIngestionSettlesExactlyOnce() throws Exception {
    for (int round = 0; round < RACE_ROUNDS; round++) {
      UUID order = new UUID(4, round);
      database.clock.set(PostgreSqlCreationFixture.START);
      database.createAllocatedOrder(order);
      ingest(event(order, "detected", CustodyEventType.TRANSFER_DETECTED, 3, FIRST_SEEN));
      processDue(worker(20));
      ingest(event(order, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, 12, LATER));
      database.clock.set(LATEST);
      byte[] raceBody = body("deeper-" + round);

      race(
          () -> worker(20).processDue(),
          () ->
              ingestCustodyEventUseCase
                  .ingest(
                      event(order, "deeper", CustodyEventType.CONFIRMATIONS_UPDATED, 20, LATEST),
                      raceBody)
                  .receiptId());
      processDue(worker(20));

      assertThat(journalCount(order)).isEqualTo(1);
      assertThat(database.queries.detail(order).order().state()).isEqualTo(PayInState.SETTLED);
      assertThat(
              database.count(
                  "SELECT count(*) FROM custody_event WHERE routing_address = ? AND status <> 'PROCESSED'",
                  PostgreSqlCreationFixture.addressOf(order)))
          .isZero();
    }
  }

  @Test
  void expirationRacingAnOnTimeThresholdObservationSettlesExactlyOnce() throws Exception {
    for (int round = 0; round < RACE_ROUNDS; round++) {
      UUID order = new UUID(5, round);
      database.clock.set(PostgreSqlCreationFixture.START);
      database.createAllocatedOrder(order);
      Instant afterExpiry = PostgreSqlCreationFixture.START.plusSeconds(1801);
      ingest(event(order, "confirmed", CustodyEventType.TRANSFER_DETECTED, 12, afterExpiry));
      database.clock.set(afterExpiry.plusMillis(1));

      race(
          () -> worker(20).processDue(),
          () -> {
            database.store.expireUnpaid(order, payIn -> payIn.expire(database.clock.instant()));
            return order;
          });
      processDue(worker(20));

      assertThat(database.queries.detail(order).order().state()).isEqualTo(PayInState.SETTLED);
      assertThat(journalCount(order)).isEqualTo(1);
      assertThat(liabilityNet(order)).isEqualTo(AMOUNT);
    }
  }

  private static void race(Callable<?> first, Callable<?> second) throws Exception {
    CyclicBarrier start = new CyclicBarrier(2);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      List<Future<?>> results = new ArrayList<>();
      for (Callable<?> task : List.of(first, second)) {
        results.add(
            executor.submit(
                () -> {
                  start.await(5, TimeUnit.SECONDS);
                  return task.call();
                }));
      }
      for (Future<?> result : results) {
        result.get(30, TimeUnit.SECONDS);
      }
    } finally {
      executor.shutdownNow();
    }
  }

  private static ProcessCustodyEventsUseCase worker(int batchSize) {
    return new ProcessCustodyEventsUseCase(
        database.eventWork(8), database.clock, batchSize, 8, UUID::randomUUID);
  }

  private static void processDue(ProcessCustodyEventsUseCase processCustodyEventsUseCase) {
    database.clock.advance(Duration.ofMillis(1));
    processCustodyEventsUseCase.processDue();
  }

  private void ingest(CustodyEvent event) {
    if (database.clock.instant().isBefore(event.eventAt())) {
      database.clock.set(event.eventAt());
    }
    ingestCustodyEventUseCase.ingest(
        event, body(event.eventId() + "|" + event.destination().value()));
  }

  private static CustodyEvent claimingDestinationOf(CustodyEvent original, UUID claimedOrder) {
    return new CustodyEvent(
        original.eventId(),
        original.type(),
        original.identity(),
        original.source(),
        ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(claimedOrder)),
        original.assetCode(),
        original.tokenContract(),
        original.amount(),
        original.blockNumber(),
        original.confirmations(),
        original.occurredAt(),
        original.eventAt());
  }

  private static byte[] body(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private static CustodyEvent event(
      UUID order, String eventId, CustodyEventType type, int confirmations, Instant eventAt) {
    return new CustodyEvent(
        eventId + "-" + order,
        type,
        TransferIdentity.evm("ETHEREUM", "0x" + order.toString().replace("-", "").repeat(2), 0),
        ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
        ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(order)),
        Optional.of("USDC"),
        Optional.empty(),
        MinorUnits.parse(AMOUNT),
        100,
        confirmations,
        OCCURRED_AT,
        eventAt);
  }

  private static String transferProgress(UUID order) throws SQLException {
    return database.text(
        "SELECT confirmations || ':' || conflicting FROM transfer WHERE pay_in_id = ?", order);
  }

  private static long journalCount() throws SQLException {
    return database.count("SELECT count(*) FROM journal_entry");
  }

  private static long journalCount(UUID order) throws SQLException {
    return database.count("SELECT count(*) FROM journal_entry WHERE pay_in_id = ?", order);
  }

  private static long historyCount() throws SQLException {
    return database.count("SELECT count(*) FROM state_history WHERE pay_in_id = ?", ORDER);
  }

  private static String liabilityNet() throws SQLException {
    return liabilityNet(ORDER);
  }

  private static String liabilityNet(UUID order) throws SQLException {
    return database.text(
        """
        SELECT coalesce(sum(CASE p.side WHEN 'CREDIT' THEN p.amount ELSE -p.amount END), 0)
        FROM ledger_posting p
        JOIN ledger_account a ON a.id = p.account_id
        JOIN journal_entry e ON e.id = p.entry_id
        WHERE a.account_type = 'MERCHANT_LIABILITY' AND e.pay_in_id = ?
        """,
        order);
  }
}
