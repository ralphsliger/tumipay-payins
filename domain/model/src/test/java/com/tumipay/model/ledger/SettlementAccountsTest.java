package com.tumipay.model.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.fixture.AssetDeploymentFixture;
import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.money.MinorUnits;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SettlementAccountsTest {

  @Test
  void settlementOfTransferFactsDebitsCustodyAndCreditsTheMerchantLiability() {
    SettlementAccounts accounts =
        new SettlementAccounts(JournalEntryFixture.custody(), JournalEntryFixture.liability());

    JournalEntry entry =
        JournalEntry.settle(
            JournalEntryFixture.ENTRY_ID,
            JournalEntryFixture.PAY_IN_ID,
            OnChainTransferFixture.facts(),
            accounts,
            JournalEntryFixture.RECORDED_AT);

    assertThat(entry.kind()).isEqualTo(EntryKind.SETTLEMENT);
    assertThat(entry.transfer()).isEqualTo(OnChainTransferFixture.identity());
    assertThat(entry.amount()).isEqualTo(MinorUnits.parse("100000000"));
    assertThat(entry.postings()).isEqualTo(JournalEntryFixture.postings());
    assertThat(entry.merchantId()).isEqualTo(JournalEntryFixture.MERCHANT_ID);
  }

  @Test
  void rejectsSwappedAccountRoles() {
    assertThatThrownBy(
            () ->
                new SettlementAccounts(
                    JournalEntryFixture.liability(), JournalEntryFixture.custody()))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void rejectsAccountsOfDifferentDeployments() {
    LedgerAccount polygonLiability =
        LedgerAccount.liability(
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            JournalEntryFixture.MERCHANT_ID,
            AssetDeploymentFixture.polygonUsdc());

    assertThatThrownBy(
            () -> new SettlementAccounts(JournalEntryFixture.custody(), polygonLiability))
        .isInstanceOf(LedgerInvariantViolation.class);
  }
}
