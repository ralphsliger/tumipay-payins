package com.tumipay.usecase.fixture;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.custodyevent.EventFold;
import com.tumipay.model.custodyevent.EventLease;
import com.tumipay.model.custodyevent.TransferGuard;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.LedgerAccount;
import com.tumipay.model.ledger.SettlementAccounts;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public final class CustodyEventFixture {

  public static final Instant OCCURRED_AT = CreationFixture.CREATED_AT.plusSeconds(60);
  public static final Instant PROCESSED_AT = CreationFixture.CREATED_AT.plusSeconds(600);
  public static final String DEPOSIT = "0x" + "2".repeat(40);
  public static final UUID RECEIPT_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
  public static final UUID LEASE_TOKEN = UUID.fromString("44444444-4444-4444-8444-444444444444");

  private CustodyEventFixture() {}

  public static AssetDeployment usdc() {
    return CreationFixture.asset().deployment();
  }

  public static AssetDeployment usdt() {
    return new AssetDeployment(
        UUID.fromString("00000000-0000-4000-8000-000000000002"),
        "USDT",
        "ETHEREUM",
        "0x" + "3".repeat(40),
        1,
        6,
        new MinorUnits(MinorUnits.MAX_VALUE));
  }

  public static TransferIdentity identity() {
    return TransferIdentity.evm("ETHEREUM", "0x" + "a".repeat(64), 0);
  }

  public static CustodyEvent event(CustodyEventType type, int confirmations, Instant eventAt) {
    return event(type, identity(), "100000000", confirmations, eventAt);
  }

  public static CustodyEvent event(
      CustodyEventType type,
      TransferIdentity identity,
      String amount,
      int confirmations,
      Instant eventAt) {
    return new CustodyEvent(
        "synthetic-" + type.name().toLowerCase() + "-" + confirmations,
        type,
        identity,
        ChainAddress.evm("ETHEREUM", "0x" + "1".repeat(40)),
        ChainAddress.evm("ETHEREUM", DEPOSIT),
        Optional.of("USDC"),
        Optional.empty(),
        MinorUnits.parse(amount),
        100,
        confirmations,
        OCCURRED_AT,
        eventAt);
  }

  public static TransferGuard guard(CustodyEvent original, boolean reorganized, boolean conflict) {
    return new TransferGuard(
        original.identity(), Optional.of(original.factsFor(usdc())), reorganized, conflict);
  }

  public static PayIn awaiting() {
    return CreationFixture.created()
        .attachAddress(
            new DepositAddress(
                CreationFixture.PAY_IN_ID,
                "SIMULATED_CUSTODY",
                ChainAddress.evm("ETHEREUM", DEPOSIT)),
            CreationFixture.CREATED_AT.plusSeconds(1))
        .payIn();
  }

  public static SettlementAccounts accounts() {
    return new SettlementAccounts(
        LedgerAccount.custody(UUID.fromString("55555555-5555-4555-8555-555555555551"), usdc()),
        LedgerAccount.liability(
            UUID.fromString("55555555-5555-4555-8555-555555555552"),
            CreationFixture.MERCHANT_ID,
            usdc()));
  }

  public static EventFold fold(
      CustodyEvent event,
      TransferGuard guard,
      Optional<PayIn> owner,
      Optional<OnChainTransfer> projection) {
    return fold(event, guard, owner, projection, Optional.empty(), false);
  }

  public static EventFold fold(
      CustodyEvent event,
      TransferGuard guard,
      Optional<PayIn> owner,
      Optional<OnChainTransfer> projection,
      Optional<JournalEntry> settlement,
      boolean otherObservationsUnresolved) {
    return new EventFold(
        new EventLease(RECEIPT_ID, LEASE_TOKEN, 1),
        event,
        Optional.of(usdc()),
        Optional.of(guard),
        owner,
        projection,
        owner.map(payIn -> accounts()),
        settlement,
        otherObservationsUnresolved);
  }

  public static OnChainTransfer projection(TransferFacts facts, int confirmations, Instant at) {
    return OnChainTransfer.detected(facts, confirmations, at);
  }
}
