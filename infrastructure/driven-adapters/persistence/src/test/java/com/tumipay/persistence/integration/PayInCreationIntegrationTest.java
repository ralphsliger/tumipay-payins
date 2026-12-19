package com.tumipay.persistence.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.creation.AllocationClaim;
import com.tumipay.model.creation.AllocationLease;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.model.creation.CreationRecord;
import com.tumipay.model.creation.NewPayIn;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.payin.AddressAllocation;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.gateways.CustodyProvider;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.persistence.fixture.PostgreSqlCreationFixture;
import com.tumipay.persistence.fixture.PostgreSqlIntegrationTest;
import com.tumipay.usecase.allocatedepositaddress.AllocateDepositAddressUseCase;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@PostgreSqlIntegrationTest
class PayInCreationIntegrationTest {

  private static final UUID ORDER = new UUID(0, 1);
  private static final UUID OTHER_ORDER = new UUID(0, 2);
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
  }

  @Test
  void providerObservesCommittedOrderAndNoOpenTransaction() {
    CustodyProvider provider =
        (id, merchant, deployment) -> {
          assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
          try {
            assertThat(database.count("SELECT count(*) FROM pay_in WHERE id = ?", id)).isEqualTo(1);
            assertThat(database.count("SELECT count(*) FROM state_history WHERE pay_in_id = ?", id))
                .isEqualTo(1);
          } catch (SQLException exception) {
            throw new AssertionError(exception);
          }
          return allocated(id);
        };

    CreationOutcome result =
        database
            .creator(provider, ORDER, 30)
            .execute(database.details("order-one", OptionalInt.empty()), "key");

    assertThat(result.status()).isEqualTo(CreationOutcome.Status.ALLOCATED);
    assertThat(database.queries.detail(ORDER).order().state())
        .isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(database.queries.detail(ORDER).stateHistory().items()).hasSize(2);
  }

  @Test
  void exactReplaySurvivesChangedDefaultsDisabledDeploymentAndCurrentExpiration()
      throws SQLException {
    database
        .creator(success(), ORDER, 30)
        .execute(database.details("order-one", OptionalInt.empty()), "key");
    byte[] original = database.store.storedReply(ORDER).body();
    database.clock.advance(Duration.ofHours(1));
    database.store.expireUnpaid(ORDER, order -> order.expire(database.clock.instant()));
    database.execute("UPDATE asset_network SET active = FALSE WHERE id = ?", deploymentId());
    database.execute(
        "UPDATE merchant SET active = FALSE WHERE id = ?", PostgreSqlCreationFixture.MERCHANT_ID);
    try {
      CustodyProvider mustNotRun =
          (id, merchant, deployment) -> {
            throw new AssertionError("Replay called custody");
          };
      CreationOutcome replay =
          database
              .creator(mustNotRun, OTHER_ORDER, 60)
              .execute(database.details("order-one", OptionalInt.empty()), "key");

      assertThat(replay.payInId()).isEqualTo(ORDER);
      assertThat(database.store.storedReply(ORDER).body()).isEqualTo(original);
      assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.EXPIRED);
      assertThat(
              database
                  .queries
                  .detail(ORDER)
                  .order()
                  .terms()
                  .asset()
                  .deployment()
                  .maximumAmount()
                  .value())
          .isEqualTo(com.tumipay.model.money.MinorUnits.MAX_VALUE);
    } finally {
      database.execute(
          "UPDATE merchant SET active = TRUE WHERE id = ?", PostgreSqlCreationFixture.MERCHANT_ID);
    }
  }

  @Test
  void transientFailureRecoversTheSameOrderAfterReconstructingAdapters() throws SQLException {
    CustodyProvider unavailable =
        (id, merchant, deployment) -> new AddressAllocation.RetryableFailure();
    CreationOutcome failed =
        database
            .creator(unavailable, ORDER, 30)
            .execute(database.details("order-one", OptionalInt.empty()), "key");
    assertThat(failed.status()).isEqualTo(CreationOutcome.Status.RETRYABLE);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.CREATED);
    database.clock.advance(Duration.ofSeconds(2));

    CreationOutcome recovered =
        new AllocateDepositAddressUseCase(database.newStore(), success(), database.clock)
            .execute(ORDER);

    assertThat(recovered.status()).isEqualTo(CreationOutcome.Status.ALLOCATED);
    assertThat(database.count("SELECT count(*) FROM pay_in")).isEqualTo(1);
    assertThat(database.count("SELECT count(*) FROM deposit_address")).isEqualTo(1);
    assertThat(
            database.count("SELECT total_attempts FROM address_request WHERE pay_in_id = ?", ORDER))
        .isEqualTo(2);
  }

  @Test
  void permanentProviderFailureIsDurableAndReplayableWithoutLedgerEffects() throws SQLException {
    CustodyProvider rejected =
        (id, merchant, deployment) -> new AddressAllocation.PermanentFailure();
    CreationOutcome outcome =
        database
            .creator(rejected, ORDER, 30)
            .execute(database.details("order-one", OptionalInt.empty()), "key");

    assertThat(outcome.status()).isEqualTo(CreationOutcome.Status.PERMANENT_FAILURE);
    assertThat(database.store.storedReply(ORDER).status()).isEqualTo(502);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.FAILED);
    assertThat(database.count("SELECT count(*) FROM outbox_notification")).isEqualTo(2);
    assertThat(
            database.count("SELECT count(*) FROM state_history WHERE financial_effect <> 'NONE'"))
        .isZero();
    assertThat(
            database
                .creator(success(), OTHER_ORDER, 30)
                .execute(database.details("order-one", OptionalInt.empty()), "key")
                .status())
        .isEqualTo(CreationOutcome.Status.PERMANENT_FAILURE);
  }

  @Test
  void staleWorkerCannotAttachOrRewriteAnyCompletedEvidence() throws SQLException {
    database.store.reserve(database.order(ORDER, "key", "order-one", 30));
    AllocationLease first = claim(ORDER);
    database.clock.advance(Duration.ofSeconds(31));
    AllocationLease second = claim(ORDER);
    complete(second);
    byte[] original = database.store.storedReply(ORDER).body();

    assertThat(complete(first).status()).isEqualTo(CreationOutcome.Status.BUSY);
    assertThat(database.store.storedReply(ORDER).body()).isEqualTo(original);
    assertThat(database.count("SELECT count(*) FROM address_guard")).isEqualTo(1);
    assertThat(database.count("SELECT count(*) FROM state_history")).isEqualTo(2);
    assertThat(database.count("SELECT count(*) FROM outbox_notification")).isEqualTo(2);
  }

  @Test
  void replyEncodingFailureRollsBackAddressHistoryNotificationAndWorkCompletion()
      throws SQLException {
    database.store.reserve(database.order(ORDER, "key", "order-one", 30));
    AllocationLease lease = claim(ORDER);
    database.failReply.set(true);

    assertThatThrownBy(() -> complete(lease)).isInstanceOf(IllegalStateException.class);
    assertThat(database.count("SELECT count(*) FROM deposit_address")).isZero();
    assertThat(database.count("SELECT count(*) FROM address_guard")).isZero();
    assertThat(database.count("SELECT count(*) FROM state_history")).isEqualTo(1);
    assertThat(database.count("SELECT count(*) FROM outbox_notification")).isEqualTo(1);
    assertThat(database.text("SELECT status FROM address_request WHERE pay_in_id = ?", ORDER))
        .isEqualTo("CLAIMED");
    database.failReply.set(false);
    database.clock.advance(Duration.ofSeconds(31));
    assertThat(complete(claim(ORDER)).status()).isEqualTo(CreationOutcome.Status.ALLOCATED);
  }

  @Test
  void failedReservationDoesNotLeavePayerOrderOrIdempotencyOrphans() throws SQLException {
    database.failNotification.set(true);
    NewPayIn order = database.order(ORDER, "key", "order-one", 30);

    assertThatThrownBy(() -> database.store.reserve(order))
        .isInstanceOf(IllegalStateException.class);
    assertThat(database.count("SELECT count(*) FROM payer")).isZero();
    assertThat(database.count("SELECT count(*) FROM pay_in")).isZero();
    assertThat(database.count("SELECT count(*) FROM api_idempotency")).isZero();
    assertThat(database.count("SELECT count(*) FROM address_request")).isZero();
  }

  @Test
  void exhaustionIsObservableAndOnlyAuditedOperatorRedriveResetsTheCycle() throws SQLException {
    database.store.reserve(database.order(ORDER, "key", "order-one", 30));
    for (int attempt = 1; attempt <= 8; attempt++) {
      database.store.retryAllocation(claim(ORDER));
      database.clock.advance(Duration.ofMinutes(5));
    }
    assertThat(database.store.claim(ORDER)).isEqualTo(new AllocationClaim.Deferred(300, true));
    assertThat(database.text("SELECT status FROM address_request WHERE pay_in_id = ?", ORDER))
        .isEqualTo("RETRY_EXHAUSTED");
    assertThat(
            database.count("SELECT total_attempts FROM address_request WHERE pay_in_id = ?", ORDER))
        .isEqualTo(8);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.CREATED);
    assertThatThrownBy(
            () ->
                database.executeAsRuntime(
                    "UPDATE address_request SET status = 'PENDING', cycle_attempts = 0, next_attempt_at = now() WHERE pay_in_id = ?",
                    ORDER))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("42501");
    assertThatThrownBy(
            () ->
                database.executeAsRuntime(
                    "SELECT redrive_address_allocation(?, 'incident-001')", ORDER))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("42501");

    database.execute("SELECT redrive_address_allocation(?, 'incident-001')", ORDER);
    assertThat(
            database.count(
                "SELECT count(*) FROM address_request_redrive WHERE pay_in_id = ?", ORDER))
        .isEqualTo(1);
    AllocationLease redriven = claim(ORDER);
    assertThat(redriven.attempt()).isEqualTo(1);
    assertThat(redriven.token()).isEqualTo(10);
    assertThat(complete(redriven).status()).isEqualTo(CreationOutcome.Status.ALLOCATED);
    assertThat(
            database.count("SELECT total_attempts FROM address_request WHERE pay_in_id = ?", ORDER))
        .isEqualTo(9);
  }

  @Test
  void allocationAfterDeadlineAttachesForReconciliationWithoutRevivingPayment() {
    database.store.reserve(database.order(ORDER, "key", "order-one", 1));
    database.clock.advance(Duration.ofSeconds(50));
    AllocationLease lease = claim(ORDER);
    database.clock.advance(Duration.ofSeconds(11));

    assertThat(complete(lease).status()).isEqualTo(CreationOutcome.Status.ALLOCATED);
    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.EXPIRED);
    assertThat(database.queries.detail(ORDER).order().depositAddress()).isPresent();
  }

  @Test
  void concurrentSameKeyReservationsHaveOneCommittedOrderAndNoOrphanPayer() throws Exception {
    NewPayIn first = database.order(ORDER, "key", "order-one", 30);
    NewPayIn second = database.order(OTHER_ORDER, "key", "order-one", 30);
    CyclicBarrier start = new CyclicBarrier(2);
    try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
      Future<CreationRecord> one =
          threads.submit(
              () -> {
                start.await(5, TimeUnit.SECONDS);
                return database.store.reserve(first);
              });
      Future<CreationRecord> two =
          threads.submit(
              () -> {
                start.await(5, TimeUnit.SECONDS);
                return database.newStore().reserve(second);
              });
      assertThat(one.get(10, TimeUnit.SECONDS).payInId())
          .isEqualTo(two.get(10, TimeUnit.SECONDS).payInId());
    }
    assertThat(database.count("SELECT count(*) FROM pay_in")).isEqualTo(1);
    assertThat(database.count("SELECT count(*) FROM payer")).isEqualTo(1);
    assertThat(database.count("SELECT count(*) FROM api_idempotency")).isEqualTo(1);
    assertThat(database.count("SELECT count(*) FROM address_request")).isEqualTo(1);
  }

  @Test
  void differentKeyCannotReuseTheSameMerchantClientOrder() {
    database.store.reserve(database.order(ORDER, "first", "order-one", 30));
    NewPayIn second = database.order(OTHER_ORDER, "second", "order-one", 30);

    assertThatThrownBy(() -> database.store.reserve(second))
        .isInstanceOf(ApplicationProblem.class)
        .hasMessage("CLIENT_ORDER_CONFLICT");
  }

  @Test
  void activeCallerTransactionCannotSpanAnAllocationCall() {
    database.store.reserve(database.order(ORDER, "key", "order-one", 30));
    assertThatThrownBy(() -> database.transaction().execute(status -> database.store.claim(ORDER)))
        .isInstanceOf(IllegalStateException.class);
  }

  private static AllocationLease claim(UUID id) {
    return ((AllocationClaim.Acquired) database.store.claim(id)).lease();
  }

  private static CreationOutcome complete(AllocationLease lease) {
    DepositAddress address = ((AddressAllocation.Allocated) allocated(lease.payInId())).address();
    return database.store.completeAllocation(
        lease,
        Optional.of(address),
        order -> order.attachAddress(address, database.clock.instant()));
  }

  private static AddressAllocation allocated(UUID id) {
    return new AddressAllocation.Allocated(
        new DepositAddress(
            id,
            "SIMULATED_CUSTODY",
            new ChainAddress("ETHEREUM", "0x00000000" + id.toString().replace("-", ""))));
  }

  private static CustodyProvider success() {
    return (id, merchant, deployment) -> allocated(id);
  }

  private static UUID deploymentId() {
    return UUID.fromString("00000000-0000-4000-8000-000000000001");
  }
}
