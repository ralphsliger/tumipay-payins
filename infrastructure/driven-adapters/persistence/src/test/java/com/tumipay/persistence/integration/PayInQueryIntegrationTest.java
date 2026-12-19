package com.tumipay.persistence.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.payin.AddressAllocation;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.gateways.CustodyProvider;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.PayInDetails;
import com.tumipay.model.payin.query.TransferPage;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.persistence.fixture.PostgreSqlCreationFixture;
import com.tumipay.persistence.fixture.PostgreSqlIntegrationTest;
import com.tumipay.usecase.creation.AllocateDepositAddressUseCase;
import com.tumipay.usecase.creation.RecoverPayInCreationUseCase;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@PostgreSqlIntegrationTest
class PayInQueryIntegrationTest {

  private static final UUID ORDER = new UUID(0, 1);
  private static final UUID OTHER_ORDER = new UUID(0, 2);
  private static final UUID DEPLOYMENT = UUID.fromString("00000000-0000-4000-8000-000000000001");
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
    create(ORDER, "order-one", "key-one");
    create(OTHER_ORDER, "order-two", "key-two");
  }

  @Test
  void transferPagesFollowRecordedTimeAndIdentifierThroughTiesWithoutOtherOrders()
      throws SQLException {
    Instant tie = PostgreSqlCreationFixture.START.plusSeconds(10);
    List<UUID> expected = new ArrayList<>();
    for (int index = 5; index >= 1; index--) {
      UUID transfer = new UUID(1, index);
      insertTransfer(transfer, ORDER, index, tie);
      expected.addFirst(transfer);
    }
    insertTransfer(new UUID(2, 1), OTHER_ORDER, 9, tie);

    List<UUID> visited = new ArrayList<>();
    Optional<TransferPage.Cursor> cursor = Optional.empty();
    int pages = 0;
    do {
      TransferPage page = database.queries.transfers(ORDER, 2, cursor);
      page.items().forEach(item -> visited.add(item.transferId()));
      cursor = page.nextCursor();
      pages++;
    } while (cursor.isPresent());

    assertThat(visited).containsExactlyElementsOf(expected);
    assertThat(pages).isEqualTo(3);
  }

  @Test
  void historyPagesAreSequenceOrderedAndCursorsCannotCrossParents() {
    HistoryPage first = database.queries.history(ORDER, 1, Optional.empty());
    HistoryPage second = database.queries.history(ORDER, 1, first.nextCursor());

    assertThat(first.items().getFirst().state()).isEqualTo(PayInState.CREATED);
    assertThat(second.items().getFirst().state()).isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(second.nextCursor()).isEmpty();
    assertThatThrownBy(() -> database.queries.history(OTHER_ORDER, 1, first.nextCursor()))
        .isInstanceOf(ApplicationProblem.class)
        .hasMessage("INVALID_REQUEST");
  }

  @Test
  void missingParentsAndUnboundedPagesAreRejected() {
    UUID missing = new UUID(9, 9);

    assertThatThrownBy(() -> database.queries.detail(missing))
        .isInstanceOf(ApplicationProblem.class)
        .hasMessage("PAY_IN_NOT_FOUND");
    assertThatThrownBy(() -> database.queries.transfers(missing, 20, Optional.empty()))
        .isInstanceOf(ApplicationProblem.class)
        .hasMessage("PAY_IN_NOT_FOUND");
    assertThatThrownBy(() -> database.queries.transfers(ORDER, 101, Optional.empty()))
        .isInstanceOf(ApplicationProblem.class)
        .hasMessage("INVALID_REQUEST");
  }

  @Test
  void detailStatementCountDoesNotGrowWithStoredTransfers() throws SQLException {
    insertTransfer(new UUID(1, 1), ORDER, 1, PostgreSqlCreationFixture.START);
    long few = statementsFor(() -> database.queries.detail(ORDER));
    for (int index = 2; index <= 60; index++) {
      insertTransfer(new UUID(1, index), ORDER, index, PostgreSqlCreationFixture.START);
    }

    long many = statementsFor(() -> database.queries.detail(ORDER));
    PayInDetails details = database.queries.detail(ORDER);

    assertThat(many).isEqualTo(few);
    assertThat(details.transfers().items()).hasSize(20);
    assertThat(details.transfers().nextCursor()).isPresent();
  }

  @Test
  void boundedExpiryRecordsHistoryAndNotificationIntentWithoutAccounting() throws SQLException {
    RecoverPayInCreationUseCase recovery =
        new RecoverPayInCreationUseCase(
            database.store,
            new AllocateDepositAddressUseCase(database.store, provider(), database.clock),
            database.clock);
    database.clock.advance(Duration.ofMinutes(31));

    recovery.expireUnpaid(1);

    assertThat(database.queries.detail(ORDER).order().state()).isEqualTo(PayInState.EXPIRED);
    assertThat(database.queries.detail(OTHER_ORDER).order().state())
        .isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(database.count("SELECT count(*) FROM state_history WHERE pay_in_id = ?", ORDER))
        .isEqualTo(3);
    assertThat(
            database.count("SELECT count(*) FROM outbox_notification WHERE pay_in_id = ?", ORDER))
        .isEqualTo(3);
    assertThat(database.count("SELECT count(*) FROM journal_entry WHERE pay_in_id = ?", ORDER))
        .isZero();
  }

  @Test
  void runtimeRoleCannotRewriteEvidenceOrTransferFacts() throws SQLException {
    assertThatThrownBy(
            () ->
                database.executeAsRuntime(
                    "UPDATE state_history SET reason = reason WHERE pay_in_id = ?", ORDER))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("42501");
    assertThatThrownBy(
            () ->
                database.executeAsRuntime(
                    "DELETE FROM outbox_notification WHERE pay_in_id = ?", ORDER))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("42501");
    UUID transfer = new UUID(3, 1);
    insertTransferAsRuntime(transfer);
    assertThatThrownBy(
            () ->
                database.executeAsRuntime(
                    "UPDATE transfer SET amount = amount + 1 WHERE id = ?", transfer))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("55000");
    assertThatThrownBy(
            () ->
                database.executeAsRuntime(
                    "UPDATE transfer SET confirmations = 0 WHERE id = ?", transfer))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("55000");
    assertThatThrownBy(
            () -> database.executeAsRuntime("DELETE FROM transfer WHERE id = ?", transfer))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("42501");
  }

  private static long statementsFor(Runnable read) {
    long before = database.statementCount();
    read.run();
    return database.statementCount() - before;
  }

  private static void create(UUID id, String clientOrderId, String key) {
    database
        .creator(provider(), id, 30)
        .execute(database.details(clientOrderId, OptionalInt.empty()), key);
  }

  private static CustodyProvider provider() {
    return (id, merchant, deployment) ->
        new AddressAllocation.Allocated(
            new DepositAddress(
                id,
                "SIMULATED_CUSTODY",
                new ChainAddress("ETHEREUM", "0x00000000" + id.toString().replace("-", ""))));
  }

  private static void insertTransfer(UUID id, UUID payInId, int logIndex, Instant recordedAt)
      throws SQLException {
    database.execute(
        """
        INSERT INTO transfer(id, pay_in_id, deployment_id, network_code, transaction_hash, log_index,
            source_address, destination_address, amount, block_number, confirmations, occurred_at,
            last_event_at, recorded_at)
        VALUES (?, ?, ?, 'ETHEREUM', ?, ?, ?, ?, 100000000, 100, 1, ?, ?, ?)
        """,
        id,
        payInId,
        DEPLOYMENT,
        "0x" + "a".repeat(63) + Integer.toHexString(logIndex % 16),
        logIndex,
        "0x" + "1".repeat(40),
        "0x00000000" + payInId.toString().replace("-", ""),
        PostgreSqlCreationFixture.START,
        PostgreSqlCreationFixture.START,
        recordedAt);
  }

  private static void insertTransferAsRuntime(UUID id) throws SQLException {
    database.executeAsRuntime(
        """
        INSERT INTO transfer(id, pay_in_id, deployment_id, network_code, transaction_hash, log_index,
            source_address, destination_address, amount, block_number, confirmations, occurred_at,
            last_event_at, recorded_at)
        VALUES (?, ?, ?, 'ETHEREUM', ?, 0, ?, ?, 1, 1, 1, now(), now(), now())
        """,
        id,
        ORDER,
        DEPLOYMENT,
        "0x" + "b".repeat(64),
        "0x" + "1".repeat(40),
        "0x" + "2".repeat(40));
  }
}
