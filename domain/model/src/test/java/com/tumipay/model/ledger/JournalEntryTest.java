package com.tumipay.model.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.fixture.AssetDeploymentFixture;
import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.money.MinorUnits;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JournalEntryTest {

  @Test
  void shouldDebitCustodyAndCreditMerchantWithEqualExactAmounts() {
    JournalEntry entry = JournalEntryFixture.settlement();

    assertThat(entry.kind()).isEqualTo(EntryKind.SETTLEMENT);
    assertThat(entry.merchantId()).isEqualTo(JournalEntryFixture.MERCHANT_ID);
    assertThat(entry.postings()).hasSize(2);
    BigInteger debits =
        entry.postings().stream()
            .filter(posting -> posting.side() == PostingSide.DEBIT)
            .map(posting -> posting.amount().value())
            .reduce(BigInteger.ZERO, BigInteger::add);
    BigInteger credits =
        entry.postings().stream()
            .filter(posting -> posting.side() == PostingSide.CREDIT)
            .map(posting -> posting.amount().value())
            .reduce(BigInteger.ZERO, BigInteger::add);
    assertThat(debits).isEqualTo(new BigInteger("100000000")).isEqualTo(credits);
  }

  @Test
  void inversePostingRequiresTheSameAccountAmountAndOppositeSide() {
    LedgerPosting original = JournalEntryFixture.postings().getFirst();
    LedgerPosting inverse = original.opposite();

    assertThat(inverse.isInverseOf(original)).isTrue();
    assertThat(original.isInverseOf(original)).isFalse();
    assertThat(inverse.isInverseOf(null)).isFalse();
    assertThat(
            new LedgerPosting(original.account(), inverse.side(), MinorUnits.parse("1"))
                .isInverseOf(original))
        .isFalse();
    assertThat(
            new LedgerPosting(JournalEntryFixture.liability(), inverse.side(), original.amount())
                .isInverseOf(original))
        .isFalse();
  }

  @Test
  void shouldRejectEmptyOneLeggedAndExtraLeggedEntries() {
    List<LedgerPosting> postings = JournalEntryFixture.postings();

    assertThatThrownBy(() -> settlement(List.of())).isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(() -> settlement(List.of(postings.get(0))))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(() -> settlement(List.of(postings.get(0), postings.get(1), postings.get(0))))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void shouldRejectUnbalancedAmounts() {
    List<LedgerPosting> postings = JournalEntryFixture.postings();
    LedgerPosting underCredit =
        new LedgerPosting(
            postings.get(1).account(), PostingSide.CREDIT, MinorUnits.parse("99999999"));

    assertThatThrownBy(() -> settlement(List.of(postings.get(0), underCredit)))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void shouldRejectReversedSettlementDirections() {
    List<LedgerPosting> reversed =
        JournalEntryFixture.postings().stream().map(LedgerPosting::opposite).toList();

    assertThatThrownBy(() -> settlement(reversed)).isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void shouldRejectSameSideAndSameAccount() {
    LedgerPosting debit = JournalEntryFixture.postings().get(0);
    LedgerAccount liability = JournalEntryFixture.liability();

    assertThatThrownBy(
            () ->
                settlement(
                    List.of(
                        debit, new LedgerPosting(liability, PostingSide.DEBIT, debit.amount()))))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(
            () ->
                settlement(
                    List.of(
                        debit,
                        new LedgerPosting(debit.account(), PostingSide.CREDIT, debit.amount()))))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void shouldRejectDifferentDeploymentEvenForTheSameAssetSymbol() {
    LedgerPosting debit = JournalEntryFixture.postings().get(0);
    LedgerAccount other =
        LedgerAccount.liability(
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            JournalEntryFixture.MERCHANT_ID,
            AssetDeploymentFixture.polygonUsdc());

    assertThatThrownBy(
            () ->
                settlement(
                    List.of(debit, new LedgerPosting(other, PostingSide.CREDIT, debit.amount()))))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void shouldRequireMerchantOnlyForLiabilityAccounts() {
    AssetDeployment deployment = AssetDeploymentFixture.ethereumUsdc();

    assertThatThrownBy(
            () ->
                new LedgerAccount(
                    JournalEntryFixture.ENTRY_ID,
                    AccountType.CUSTODY_ASSET,
                    deployment,
                    Optional.of(JournalEntryFixture.MERCHANT_ID)))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(
            () ->
                new LedgerAccount(
                    JournalEntryFixture.ENTRY_ID,
                    AccountType.MERCHANT_LIABILITY,
                    deployment,
                    Optional.empty()))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void shouldDefensivelyCopyPostingsAndExposeAnImmutableJournal() {
    List<LedgerPosting> mutable = new ArrayList<>(JournalEntryFixture.postings());
    JournalEntry entry = settlement(mutable);
    mutable.clear();

    assertThat(entry.postings()).hasSize(2);
    assertThatThrownBy(() -> entry.postings().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void shouldAppendExactInverseWithoutMutatingOriginal() {
    JournalEntry original = JournalEntryFixture.settlement();

    JournalEntry reversal =
        original.reverse(JournalEntryFixture.REVERSAL_ID, original.recordedAt().plusSeconds(1));

    assertThat(reversal.isExactReversalOf(original)).isTrue();
    assertThat(reversal.kind()).isEqualTo(EntryKind.REVERSAL);
    assertThat(reversal.reversesEntryId()).contains(original.id());
    assertThat(original.kind()).isEqualTo(EntryKind.SETTLEMENT);
    assertThat(original.reversesEntryId()).isEmpty();
    assertThat(original.postings()).isEqualTo(JournalEntryFixture.postings());
  }

  @Test
  void shouldRejectReversalOfReversalAndReusedIdentityAndEarlierTime() {
    JournalEntry original = JournalEntryFixture.settlement();
    JournalEntry reversal =
        original.reverse(JournalEntryFixture.REVERSAL_ID, original.recordedAt().plusSeconds(1));

    assertThatThrownBy(
            () ->
                reversal.reverse(
                    JournalEntryFixture.PAY_IN_ID, original.recordedAt().plusSeconds(2)))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(() -> original.reverse(original.id(), original.recordedAt()))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(
            () ->
                original.reverse(
                    JournalEntryFixture.REVERSAL_ID, original.recordedAt().minusNanos(1)))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void shouldRejectBalancedButDifferentReversalAccounts() {
    JournalEntry original = JournalEntryFixture.settlement();
    MinorUnits amount = original.amount();
    LedgerAccount otherLiability =
        LedgerAccount.liability(
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            JournalEntryFixture.MERCHANT_ID,
            original.deployment());

    assertThatThrownBy(
            () ->
                JournalEntry.reversal(
                    JournalEntryFixture.REVERSAL_ID,
                    original,
                    List.of(
                        new LedgerPosting(otherLiability, PostingSide.DEBIT, amount),
                        new LedgerPosting(
                            JournalEntryFixture.custody(), PostingSide.CREDIT, amount)),
                    original.recordedAt().plusSeconds(1)))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  private static JournalEntry settlement(List<LedgerPosting> postings) {
    return JournalEntry.settlement(
        JournalEntryFixture.ENTRY_ID,
        JournalEntryFixture.PAY_IN_ID,
        OnChainTransferFixture.identity(),
        MinorUnits.parse("100000000"),
        postings,
        JournalEntryFixture.RECORDED_AT);
  }
}
