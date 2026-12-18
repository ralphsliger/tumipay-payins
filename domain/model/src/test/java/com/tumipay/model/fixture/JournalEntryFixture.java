package com.tumipay.model.fixture;

import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.LedgerAccount;
import com.tumipay.model.ledger.LedgerPosting;
import com.tumipay.model.ledger.PostingSide;
import com.tumipay.model.money.MinorUnits;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class JournalEntryFixture {

  public static final UUID MERCHANT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
  public static final UUID PAY_IN_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
  public static final UUID ENTRY_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
  public static final UUID REVERSAL_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
  public static final Instant RECORDED_AT = Instant.parse("2026-12-18T12:10:00Z");

  private JournalEntryFixture() {}

  public static LedgerAccount custody() {
    return LedgerAccount.custody(
        UUID.fromString("55555555-5555-4555-8555-555555555555"),
        AssetDeploymentFixture.ethereumUsdc());
  }

  public static LedgerAccount liability() {
    return LedgerAccount.liability(
        UUID.fromString("66666666-6666-4666-8666-666666666666"),
        MERCHANT_ID,
        AssetDeploymentFixture.ethereumUsdc());
  }

  public static List<LedgerPosting> postings() {
    MinorUnits amount = MinorUnits.parse("100000000");
    return List.of(
        new LedgerPosting(custody(), PostingSide.DEBIT, amount),
        new LedgerPosting(liability(), PostingSide.CREDIT, amount));
  }

  public static JournalEntry settlement() {
    return JournalEntry.settlement(
        ENTRY_ID,
        PAY_IN_ID,
        OnChainTransferFixture.identity(),
        MinorUnits.parse("100000000"),
        postings(),
        RECORDED_AT);
  }
}
