package com.tumipay.persistence.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.persistence.fixture.PostgreSqlCreationFixture;
import com.tumipay.persistence.fixture.PostgreSqlIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@PostgreSqlIntegrationTest
class LedgerConstraintIntegrationTest {

  private static final UUID ORDER = UUID.fromString("66666666-6666-4666-8666-666666666666");
  private static final UUID USDC_ETHEREUM = UUID.fromString("00000000-0000-4000-8000-000000000001");
  private static final UUID USDT_ETHEREUM = UUID.fromString("00000000-0000-4000-8000-000000000002");
  private static final UUID SETTLEMENT = UUID.fromString("10000000-0000-4000-8000-000000000001");
  private static final UUID REVERSAL = UUID.fromString("10000000-0000-4000-8000-000000000002");
  private static final BigDecimal AMOUNT = new BigDecimal("100000000");
  private static final String HASH = "0x" + "a".repeat(64);
  private static final Instant POSTED_AT = PostgreSqlCreationFixture.START.plusSeconds(60);
  private static PostgreSqlCreationFixture database;

  @BeforeAll
  static void openDatabase() throws SQLException {
    database = new PostgreSqlCreationFixture();
  }

  @AfterAll
  static void closeDatabase() {
    database.close();
  }

  @BeforeEach
  void resetDatabase() throws SQLException {
    database.reset();
    database.createAllocatedOrder(ORDER);
  }

  @Test
  void settlementOfATransferWithAnotherAmountIsRejectedAtCommit() throws SQLException {
    assertCommitRejected(
        connection -> {
          recordTransfer(connection, new BigDecimal("99999999"));
          insertEntry(connection, SETTLEMENT, "SETTLEMENT", null, AMOUNT);
          insertPosting(connection, SETTLEMENT, custody(USDC_ETHEREUM), "DEBIT", AMOUNT);
          insertPosting(connection, SETTLEMENT, liability(USDC_ETHEREUM), "CREDIT", AMOUNT);
          settleOrder(connection, SETTLEMENT);
        },
        "23514");
  }

  @Test
  void settlementWithoutARecordedTransferIsRejectedAtCommit() throws SQLException {
    assertCommitRejected(
        connection -> {
          insertEntry(connection, SETTLEMENT, "SETTLEMENT", null, AMOUNT);
          insertPosting(connection, SETTLEMENT, custody(USDC_ETHEREUM), "DEBIT", AMOUNT);
          insertPosting(connection, SETTLEMENT, liability(USDC_ETHEREUM), "CREDIT", AMOUNT);
          settleOrder(connection, SETTLEMENT);
        },
        "23514");
  }

  @Test
  void provisionsOneCustodyAccountPerDeploymentAndOneLiabilityPerMerchantDeployment()
      throws SQLException {
    assertThat(
            database.count(
                "SELECT count(*) FROM ledger_account WHERE account_type = ?", "CUSTODY_ASSET"))
        .isEqualTo(database.count("SELECT count(*) FROM asset_network"));
    assertThat(
            database.count(
                "SELECT count(*) FROM ledger_account WHERE account_type = 'MERCHANT_LIABILITY'"))
        .isEqualTo(
            database.count("SELECT count(*) FROM asset_network")
                * database.count("SELECT count(*) FROM merchant"));
  }

  @Test
  void balancedSettlementWithHistoryAndReferenceCommits() throws SQLException {
    try (Connection connection = transaction()) {
      settle(connection, SETTLEMENT, AMOUNT, AMOUNT, liability(USDC_ETHEREUM));
      connection.commit();
    }

    assertThat(database.count("SELECT count(*) FROM ledger_posting WHERE entry_id = ?", SETTLEMENT))
        .isEqualTo(2);
  }

  @Test
  void unbalancedPostingsAreRejectedAtCommit() throws SQLException {
    assertCommitRejected(
        connection ->
            settle(
                connection,
                SETTLEMENT,
                AMOUNT,
                new BigDecimal("99999999"),
                liability(USDC_ETHEREUM)),
        "23514");
  }

  @Test
  void headerWithoutPostingsIsRejectedAtCommit() throws SQLException {
    assertCommitRejected(
        connection -> {
          insertEntry(connection, SETTLEMENT, "SETTLEMENT", null, AMOUNT);
          settleOrder(connection, SETTLEMENT);
        },
        "23514");
  }

  @Test
  void creditToAnotherDeploymentLiabilityIsRejectedAtCommit() throws SQLException {
    assertCommitRejected(
        connection -> settle(connection, SETTLEMENT, AMOUNT, AMOUNT, liability(USDT_ETHEREUM)),
        "23514");
  }

  @Test
  void settlementWithoutItsHistoryTransitionIsRejectedAtCommit() throws SQLException {
    assertCommitRejected(
        connection -> {
          insertEntry(connection, SETTLEMENT, "SETTLEMENT", null, AMOUNT);
          insertPosting(connection, SETTLEMENT, custody(USDC_ETHEREUM), "DEBIT", AMOUNT);
          insertPosting(connection, SETTLEMENT, liability(USDC_ETHEREUM), "CREDIT", AMOUNT);
          update(
              connection,
              """
              UPDATE pay_in SET state = 'SETTLED', settlement_entry_id = ?,
                  candidate_transaction_hash = ?, candidate_log_index = 0
              WHERE id = ?
              """,
              SETTLEMENT,
              HASH,
              ORDER);
        },
        "23514");
  }

  @Test
  void thirdLegIsRejectedImmediately() throws SQLException {
    commitSettlement();

    assertRejected(
        connection ->
            insertPosting(connection, SETTLEMENT, custody(USDC_ETHEREUM), "DEBIT", AMOUNT),
        "23505");
  }

  @Test
  void secondSettlementOfTheOrderIsRejected() throws SQLException {
    commitSettlement();

    assertRejected(
        connection ->
            insertEntry(
                connection,
                UUID.fromString("10000000-0000-4000-8000-000000000009"),
                "SETTLEMENT",
                null,
                AMOUNT),
        "23505");
  }

  @Test
  void exactReversalCommitsOnceAndSecondReversalIsRejected() throws SQLException {
    commitSettlement();
    try (Connection connection = transaction()) {
      reverse(connection, REVERSAL, liability(USDC_ETHEREUM), custody(USDC_ETHEREUM));
      connection.commit();
    }

    assertRejected(
        connection ->
            insertEntry(
                connection,
                UUID.fromString("10000000-0000-4000-8000-000000000003"),
                "REVERSAL",
                SETTLEMENT,
                AMOUNT),
        "23505");
  }

  @Test
  void reversalThatDoesNotInvertTheOriginalAccountsIsRejectedAtCommit() throws SQLException {
    commitSettlement();

    assertCommitRejected(
        connection ->
            reverse(connection, REVERSAL, custody(USDC_ETHEREUM), liability(USDC_ETHEREUM)),
        "23514");
  }

  @Test
  void reversalOfAReversalIsRejectedAtCommit() throws SQLException {
    commitSettlement();
    try (Connection connection = transaction()) {
      reverse(connection, REVERSAL, liability(USDC_ETHEREUM), custody(USDC_ETHEREUM));
      connection.commit();
    }

    assertCommitRejected(
        connection ->
            insertEntry(
                connection,
                UUID.fromString("10000000-0000-4000-8000-000000000004"),
                "REVERSAL",
                REVERSAL,
                AMOUNT),
        "23514");
  }

  @Test
  void committedAccountingIsImmutableForRuntimeAndOwner() throws SQLException {
    commitSettlement();

    assertThatThrownBy(() -> database.executeAsRuntime("UPDATE ledger_posting SET amount = 1"))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("42501");
    assertThatThrownBy(() -> database.executeAsRuntime("DELETE FROM journal_entry"))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("42501");
    assertThatThrownBy(() -> database.execute("UPDATE ledger_posting SET amount = 1"))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining(
            "Ledger records are append-only: ledger_posting rows cannot be updated or deleted")
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("55000");
    assertThatThrownBy(() -> database.execute("DELETE FROM journal_entry"))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining(
            "Ledger records are append-only: journal_entry rows cannot be updated or deleted")
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("55000");
    assertThatThrownBy(
            () ->
                database.executeAsRuntime(
                    "UPDATE pay_in SET settlement_entry_id = NULL WHERE id = ?", ORDER))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("55000");
  }

  @Test
  void agreedDeploymentDenominationCannotChangeOrDiverge() throws SQLException {
    assertThatThrownBy(
            () ->
                database.execute(
                    "UPDATE asset_network SET max_amount = 1 WHERE id = ?", USDC_ETHEREUM))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("55000");
    UUID copy = UUID.fromString("88888888-8888-4888-8888-888888888888");
    database.execute(
        """
        INSERT INTO payer SELECT (jsonb_populate_record(NULL::payer,
            to_jsonb(p) || jsonb_build_object('id', ?::text))).* FROM payer p WHERE id = ?
        """,
        copy.toString(),
        ORDER);
    assertThatThrownBy(
            () ->
                database.execute(
                    """
                    INSERT INTO pay_in SELECT (jsonb_populate_record(NULL::pay_in,
                        to_jsonb(o) || jsonb_build_object('id', ?::text, 'payer_id', ?::text,
                            'client_order_id', 'diverging', 'decimals', 18))).* FROM pay_in o
                    WHERE id = ?
                    """,
                    copy.toString(),
                    copy.toString(),
                    ORDER))
        .isInstanceOf(SQLException.class)
        .extracting(error -> ((SQLException) error).getSQLState())
        .isEqualTo("23503");
  }

  private void commitSettlement() throws SQLException {
    try (Connection connection = transaction()) {
      settle(connection, SETTLEMENT, AMOUNT, AMOUNT, liability(USDC_ETHEREUM));
      connection.commit();
    }
  }

  private static void settle(
      Connection connection, UUID entry, BigDecimal debit, BigDecimal credit, UUID creditAccount)
      throws SQLException {
    recordTransfer(connection, AMOUNT);
    insertEntry(connection, entry, "SETTLEMENT", null, AMOUNT);
    insertPosting(connection, entry, custody(USDC_ETHEREUM), "DEBIT", debit);
    insertPosting(connection, entry, creditAccount, "CREDIT", credit);
    settleOrder(connection, entry);
  }

  private static void settleOrder(Connection connection, UUID entry) throws SQLException {
    update(
        connection,
        """
        INSERT INTO state_history(pay_in_id, sequence, previous_state, state, reason,
            financial_effect, changed_at, hold_reasons)
        VALUES (?, 3, 'AWAITING_PAYMENT', 'SETTLED', 'SETTLEMENT_POSTED', 'SETTLEMENT', ?, '')
        """,
        ORDER,
        POSTED_AT);
    update(
        connection,
        """
        UPDATE pay_in SET state = 'SETTLED', history_sequence = 3, changed_at = ?,
            settlement_entry_id = ?, candidate_transaction_hash = ?, candidate_log_index = 0
        WHERE id = ?
        """,
        POSTED_AT,
        entry,
        HASH,
        ORDER);
  }

  private static void reverse(Connection connection, UUID entry, UUID debit, UUID credit)
      throws SQLException {
    insertEntry(connection, entry, "REVERSAL", SETTLEMENT, AMOUNT);
    insertPosting(connection, entry, debit, "DEBIT", AMOUNT);
    insertPosting(connection, entry, credit, "CREDIT", AMOUNT);
    update(
        connection,
        """
        INSERT INTO state_history(pay_in_id, sequence, previous_state, state, reason,
            financial_effect, changed_at, hold_reasons)
        VALUES (?, 4, 'SETTLED', 'ON_HOLD', 'SETTLEMENT_REVERSED', 'REVERSAL', ?, 'REORGANIZED')
        """,
        ORDER,
        POSTED_AT);
    update(
        connection,
        """
        UPDATE pay_in SET state = 'ON_HOLD', hold_reasons = 'REORGANIZED', history_sequence = 4,
            reversal_entry_id = ?
        WHERE id = ?
        """,
        entry,
        ORDER);
  }

  private static void insertEntry(
      Connection connection, UUID entry, String kind, UUID reverses, BigDecimal amount)
      throws SQLException {
    update(
        connection,
        """
        INSERT INTO journal_entry(id, kind, pay_in_id, merchant_id, deployment_id, network_code,
            transaction_hash, log_index, amount, reverses_entry_id, recorded_at)
        VALUES (?, ?, ?, ?, ?, 'ETHEREUM', ?, 0, ?, ?, ?)
        """,
        entry,
        kind,
        ORDER,
        PostgreSqlCreationFixture.MERCHANT_ID,
        USDC_ETHEREUM,
        HASH,
        amount,
        reverses,
        POSTED_AT);
  }

  private static void recordTransfer(Connection connection, BigDecimal amount) throws SQLException {
    update(
        connection,
        """
        INSERT INTO transfer(id, pay_in_id, deployment_id, network_code, transaction_hash, log_index,
            source_address, destination_address, amount, block_number, confirmations, occurred_at,
            last_event_at, recorded_at)
        SELECT gen_random_uuid(), ?, ?, 'ETHEREUM', ?, 0, ?, address, ?, 100, 12, ?, ?, ?
        FROM deposit_address WHERE pay_in_id = ?
        ON CONFLICT (network_code, transaction_hash, log_index) DO NOTHING
        """,
        ORDER,
        USDC_ETHEREUM,
        HASH,
        "0x" + "1".repeat(40),
        amount,
        POSTED_AT,
        POSTED_AT,
        POSTED_AT,
        ORDER);
  }

  private static void insertPosting(
      Connection connection, UUID entry, UUID account, String side, BigDecimal amount)
      throws SQLException {
    update(
        connection,
        "INSERT INTO ledger_posting(entry_id, account_id, side, amount) VALUES (?, ?, ?, ?)",
        entry,
        account,
        side,
        amount);
  }

  private static UUID custody(UUID deployment) throws SQLException {
    return UUID.fromString(
        database.text(
            "SELECT id FROM ledger_account WHERE account_type = 'CUSTODY_ASSET' AND deployment_id = ?",
            deployment));
  }

  private static UUID liability(UUID deployment) throws SQLException {
    return UUID.fromString(
        database.text(
            """
            SELECT id FROM ledger_account
            WHERE account_type = 'MERCHANT_LIABILITY' AND deployment_id = ? AND merchant_id = ?
            """,
            deployment,
            PostgreSqlCreationFixture.MERCHANT_ID));
  }

  private static Connection transaction() throws SQLException {
    Connection connection = database.runtimeConnection();
    connection.setAutoCommit(false);
    return connection;
  }

  private static void assertCommitRejected(SqlWork work, String sqlState) throws SQLException {
    long entriesBefore = database.count("SELECT count(*) FROM journal_entry");
    long postingsBefore = database.count("SELECT count(*) FROM ledger_posting");
    String stateBefore = database.text("SELECT state FROM pay_in WHERE id = ?", ORDER);
    try (Connection connection = transaction()) {
      work.run(connection);
      assertThatThrownBy(connection::commit)
          .isInstanceOf(SQLException.class)
          .extracting(error -> ((SQLException) error).getSQLState())
          .isEqualTo(sqlState);
    }
    assertThat(database.count("SELECT count(*) FROM journal_entry")).isEqualTo(entriesBefore);
    assertThat(database.count("SELECT count(*) FROM ledger_posting")).isEqualTo(postingsBefore);
    assertThat(database.text("SELECT state FROM pay_in WHERE id = ?", ORDER))
        .isEqualTo(stateBefore);
  }

  private static void assertRejected(SqlWork work, String sqlState) throws SQLException {
    try (Connection connection = transaction()) {
      assertThatThrownBy(() -> work.run(connection))
          .isInstanceOf(SQLException.class)
          .extracting(error -> ((SQLException) error).getSQLState())
          .isEqualTo(sqlState);
      connection.rollback();
    }
  }

  private static void update(Connection connection, String sql, Object... arguments)
      throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int index = 0; index < arguments.length; index++) {
        Object value = arguments[index];
        statement.setObject(
            index + 1, value instanceof Instant instant ? instant.atOffset(ZoneOffset.UTC) : value);
      }
      statement.executeUpdate();
    }
  }

  @FunctionalInterface
  private interface SqlWork {
    void run(Connection connection) throws SQLException;
  }
}
