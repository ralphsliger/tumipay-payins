package com.tumipay.persistence.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.ledger.MerchantBalance;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.adapter.JpaJournalQuery;
import com.tumipay.persistence.adapter.JpaMerchantDirectory;
import com.tumipay.persistence.fixture.PostgreSqlCreationFixture;
import com.tumipay.persistence.fixture.PostgreSqlIntegrationTest;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import com.tumipay.usecase.processcustodyevents.ProcessCustodyEventsUseCase;
import com.tumipay.usecase.querymerchantbalance.QueryMerchantBalanceUseCase;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@PostgreSqlIntegrationTest
class MerchantBalanceIntegrationTest {

  private static final UUID OTHER_MERCHANT =
      UUID.fromString("33333333-3333-4333-8333-333333333333");
  private static final Instant OCCURRED_AT = PostgreSqlCreationFixture.START.plusSeconds(60);
  private static PostgreSqlCreationFixture database;
  private IngestCustodyEventUseCase ingestCustodyEventUseCase;
  private ProcessCustodyEventsUseCase processCustodyEventsUseCase;
  private QueryMerchantBalanceUseCase queryMerchantBalanceUseCase;

  @BeforeAll
  static void openDatabase() throws SQLException {
    database = new PostgreSqlCreationFixture();
    database.execute(
        "INSERT INTO merchant (id, name, signing_key_reference) VALUES (?, 'Other merchant', 'OTHER_MERCHANT_SECRET')",
        OTHER_MERCHANT);
    database.execute(
        """
        INSERT INTO asset_network (id, asset_code, network_code, token_identifier,
            deployment_version, decimals, max_amount, active)
        VALUES ('00000000-0000-4000-8000-000000000005', 'USDC', 'ETHEREUM',
            '0x0000000000000000000000000000000000000005', 2, 18,
            115792089237316195423570985008687907853269984665640564039457584007913129639935, FALSE)
        """);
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
    queryMerchantBalanceUseCase =
        new QueryMerchantBalanceUseCase(
            new JpaMerchantDirectory(database.entityManager),
            database.assets,
            new JpaJournalQuery(database.entityManager));
  }

  @Test
  void balanceIsTheExactSumOfSettledLiabilityPostings() throws SQLException {
    settle(new UUID(5, 1), PostgreSqlCreationFixture.MERCHANT_ID);
    settle(new UUID(5, 2), PostgreSqlCreationFixture.MERCHANT_ID);

    MerchantBalance balance =
        queryMerchantBalanceUseCase.balance(PostgreSqlCreationFixture.MERCHANT_ID, "USDC");

    assertThat(balance.units()).isEqualTo(new BigInteger("200000000000000000000"));
    assertThat(balance.decimals()).isEqualTo(18);
  }

  @Test
  void balancesAreIsolatedBetweenMerchantsAndAssets() throws SQLException {
    settle(new UUID(5, 3), PostgreSqlCreationFixture.MERCHANT_ID);
    settle(new UUID(5, 4), OTHER_MERCHANT);
    settle(new UUID(5, 5), OTHER_MERCHANT);

    assertThat(
            queryMerchantBalanceUseCase
                .balance(PostgreSqlCreationFixture.MERCHANT_ID, "USDC")
                .units())
        .isEqualTo(new BigInteger("100000000000000000000"));
    assertThat(queryMerchantBalanceUseCase.balance(OTHER_MERCHANT, "USDC").units())
        .isEqualTo(new BigInteger("200000000000000000000"));
    assertThat(
            queryMerchantBalanceUseCase
                .balance(PostgreSqlCreationFixture.MERCHANT_ID, "USDT")
                .units())
        .isZero();
    assertThat(
            queryMerchantBalanceUseCase
                .balance(PostgreSqlCreationFixture.MERCHANT_ID, "USDT")
                .decimals())
        .isEqualTo(6);
  }

  @Test
  void differentlyDenominatedDeploymentsAreRescaledExactlyBeforeSumming() throws SQLException {
    settle(new UUID(5, 6), PostgreSqlCreationFixture.MERCHANT_ID);
    database.execute(
        "UPDATE asset_network SET active = FALSE WHERE asset_code = 'USDC' AND network_code = 'ETHEREUM'");
    database.execute(
        "UPDATE asset_network SET active = TRUE WHERE asset_code = 'USDC' AND network_code = 'ETHEREUM' AND deployment_version = 2");
    settle(new UUID(5, 7), PostgreSqlCreationFixture.MERCHANT_ID);

    MerchantBalance balance =
        queryMerchantBalanceUseCase.balance(PostgreSqlCreationFixture.MERCHANT_ID, "USDC");

    assertThat(
            database.text(
                "SELECT string_agg(d.decimals || ':' || o.expected_amount, ',' ORDER BY d.decimals) FROM pay_in o JOIN asset_network d ON d.id = o.deployment_id"))
        .isEqualTo("6:100000000,18:100000000");
    assertThat(balance.units()).isEqualTo(new BigInteger("100000000000100000000"));
    assertThat(balance.decimals()).isEqualTo(18);
  }

  @Test
  void reversedSettlementNoLongerContributesToTheBalance() throws SQLException {
    UUID reversed = new UUID(5, 8);
    settle(reversed, PostgreSqlCreationFixture.MERCHANT_ID);
    settle(new UUID(5, 9), PostgreSqlCreationFixture.MERCHANT_ID);

    observe(reversed, "reorged", CustodyEventType.TRANSFER_REORGED, OCCURRED_AT.plusSeconds(120));

    assertThat(database.count("SELECT count(*) FROM journal_entry WHERE kind = 'REVERSAL'"))
        .isEqualTo(1);
    assertThat(
            queryMerchantBalanceUseCase
                .balance(PostgreSqlCreationFixture.MERCHANT_ID, "USDC")
                .units())
        .isEqualTo(new BigInteger("100000000000000000000"));
  }

  private void settle(UUID order, UUID merchant) {
    database.clock.set(PostgreSqlCreationFixture.START);
    CreationDetails template = database.details("order-" + order, OptionalInt.empty());
    database
        .creator(PostgreSqlCreationFixture.allocatingProvider(), order, 30)
        .execute(
            new CreationDetails(
                merchant,
                template.clientOrderId(),
                template.expectedAmount(),
                template.assetCode(),
                template.networkCode(),
                template.countryCode(),
                template.webhookUrl(),
                template.payer(),
                template.description(),
                template.expirationMinutes(),
                template.metadata()),
            "key-" + order);
    observe(
        order, "confirmed", CustodyEventType.CONFIRMATIONS_UPDATED, OCCURRED_AT.plusSeconds(60));
  }

  private void observe(UUID order, String name, CustodyEventType type, Instant eventAt) {
    if (database.clock.instant().isBefore(eventAt)) {
      database.clock.set(eventAt);
    }
    CustodyEvent event =
        new CustodyEvent(
            name + "-" + order,
            type,
            TransferIdentity.evm("ETHEREUM", "0x" + order.toString().replace("-", "").repeat(2), 0),
            ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
            ChainAddress.evm("ETHEREUM", PostgreSqlCreationFixture.addressOf(order)),
            Optional.of("USDC"),
            Optional.empty(),
            MinorUnits.parse("100000000"),
            100,
            12,
            OCCURRED_AT,
            eventAt);
    ingestCustodyEventUseCase.ingest(
        event, (event.eventId() + "|" + type).getBytes(StandardCharsets.UTF_8));
    database.clock.advance(Duration.ofMillis(1));
    processCustodyEventsUseCase.processDue();
  }
}
