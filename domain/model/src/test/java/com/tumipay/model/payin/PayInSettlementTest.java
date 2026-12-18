package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.AssetDeploymentFixture;
import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.fixture.PayInFixture;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.LedgerAccount;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.ledger.LedgerPosting;
import com.tumipay.model.ledger.PostingSide;
import com.tumipay.model.money.MinorUnits;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class PayInSettlementTest {

  private static final UUID FOREIGN_ID = UUID.fromString("77777777-7777-4777-8777-777777777777");

  @Test
  void confirmedAndSettledComposeAsDistinctContiguousEffects() {
    var transfer = OnChainTransferFixture.transfer(12);
    var confirmed =
        PayInFixture.awaiting()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);
    var settlement =
        confirmed
            .payIn()
            .recordSettlement(
                transfer,
                PayInFixture.safety(transfer),
                JournalEntryFixture.settlement(),
                PayInFixture.PROCESSED_AT);
    var composed = confirmed.andThen(settlement);

    assertThat(composed.transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.CONFIRMED, PayInState.SETTLED);
    assertThat(composed.transitions())
        .extracting(PayInTransition::sequence)
        .containsExactly(3L, 4L);
    assertThat(composed.transitions())
        .extracting(PayInTransition::financialEffect)
        .containsExactly(FinancialEffect.NONE, FinancialEffect.SETTLEMENT);
    assertThat(composed.journal())
        .hasValueSatisfying(
            entry -> assertThat(entry.id()).isEqualTo(JournalEntryFixture.ENTRY_ID));
  }

  @ParameterizedTest
  @EnumSource(
      value = PaymentSafety.Status.class,
      names = {"PENDING_OBSERVATIONS", "CONFLICTED", "REORGED"})
  void knownSafetyBarriersPreventCreditEvenAfterConfirmation(PaymentSafety.Status status) {
    var transfer = OnChainTransferFixture.transfer(12);

    assertThatThrownBy(
            () ->
                PayInFixture.confirmed()
                    .recordSettlement(
                        transfer,
                        PayInFixture.safety(transfer, status),
                        JournalEntryFixture.settlement(),
                        PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @ParameterizedTest
  @MethodSource("foreignSafety")
  void settlementRejectsSafetyEvidenceFromAnotherScope(PaymentSafety safety) {
    assertThatThrownBy(
            () ->
                PayInFixture.confirmed()
                    .recordSettlement(
                        OnChainTransferFixture.transfer(12),
                        safety,
                        JournalEntryFixture.settlement(),
                        PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  static Stream<PaymentSafety> foreignSafety() {
    return Stream.of(
        new PaymentSafety(
            FOREIGN_ID,
            OnChainTransferFixture.identity(),
            AssetDeploymentFixture.ethereumUsdc().id(),
            PaymentSafety.Status.CLEAR),
        new PaymentSafety(
            JournalEntryFixture.PAY_IN_ID,
            PayInFixture.additionalTransfer().facts().identity(),
            AssetDeploymentFixture.ethereumUsdc().id(),
            PaymentSafety.Status.CLEAR),
        new PaymentSafety(
            JournalEntryFixture.PAY_IN_ID,
            OnChainTransferFixture.identity(),
            FOREIGN_ID,
            PaymentSafety.Status.CLEAR));
  }

  @ParameterizedTest
  @MethodSource("foreignJournals")
  void wrongJournalCannotCreditOrRehydrateOrder(String mismatch, JournalEntry journal) {
    var transfer = OnChainTransferFixture.transfer(12);

    assertThatThrownBy(
            () ->
                PayInFixture.confirmed()
                    .recordSettlement(
                        transfer,
                        PayInFixture.safety(transfer),
                        journal,
                        PayInFixture.PROCESSED_AT))
        .as(mismatch)
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(
            () ->
                PayIn.restore(
                    PayInFixture.settled().snapshot(), Optional.of(journal), Optional.empty()))
        .as(mismatch)
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  static Stream<Arguments> foreignJournals() {
    var original = JournalEntryFixture.settlement();
    var amount = MinorUnits.parse("99000000");
    var wrongAmount =
        List.of(
            new LedgerPosting(JournalEntryFixture.custody(), PostingSide.DEBIT, amount),
            new LedgerPosting(JournalEntryFixture.liability(), PostingSide.CREDIT, amount));
    var wrongMerchant =
        LedgerAccount.liability(
            JournalEntryFixture.liability().id(),
            FOREIGN_ID,
            AssetDeploymentFixture.ethereumUsdc());
    var wrongOwner =
        List.of(
            JournalEntryFixture.postings().get(0),
            new LedgerPosting(wrongMerchant, PostingSide.CREDIT, original.amount()));
    var deployment = AssetDeploymentFixture.ethereumUsdc();
    var changedPrecision =
        new com.tumipay.model.asset.AssetDeployment(
            deployment.id(),
            deployment.assetCode(),
            deployment.networkCode(),
            deployment.tokenIdentifier(),
            2,
            18,
            deployment.maximumAmount());
    var otherDeployment =
        List.of(
            new LedgerPosting(
                LedgerAccount.custody(JournalEntryFixture.custody().id(), changedPrecision),
                PostingSide.DEBIT,
                original.amount()),
            new LedgerPosting(
                LedgerAccount.liability(
                    JournalEntryFixture.liability().id(),
                    JournalEntryFixture.MERCHANT_ID,
                    changedPrecision),
                PostingSide.CREDIT,
                original.amount()));
    return Stream.of(
        Arguments.of(
            "order",
            JournalEntry.settlement(
                original.id(),
                FOREIGN_ID,
                original.transfer(),
                original.amount(),
                original.postings(),
                original.recordedAt())),
        Arguments.of(
            "transfer",
            JournalEntry.settlement(
                original.id(),
                original.payInId(),
                PayInFixture.additionalTransfer().facts().identity(),
                original.amount(),
                original.postings(),
                original.recordedAt())),
        Arguments.of(
            "amount",
            JournalEntry.settlement(
                original.id(),
                original.payInId(),
                original.transfer(),
                amount,
                wrongAmount,
                original.recordedAt())),
        Arguments.of(
            "merchant",
            JournalEntry.settlement(
                original.id(),
                original.payInId(),
                original.transfer(),
                original.amount(),
                wrongOwner,
                original.recordedAt())),
        Arguments.of(
            "deployment",
            JournalEntry.settlement(
                original.id(),
                original.payInId(),
                original.transfer(),
                original.amount(),
                otherDeployment,
                original.recordedAt())));
  }

  @Test
  void currentCanonicalTransferMustStillBeConfirmedAndUnconflicted() {
    var transfer = OnChainTransferFixture.transfer(12);
    var conflict =
        transfer.updateConfirmations(
            OnChainTransferFixture.withAmount(transfer.facts(), "99000000"),
            12,
            transfer.lastEventAt().plusSeconds(1));
    for (var unsafe :
        List.of(
            OnChainTransferFixture.transfer(11),
            PayInFixture.reorganized(transfer).after(),
            conflict)) {
      assertThatThrownBy(
              () ->
                  PayInFixture.confirmed()
                      .recordSettlement(
                          unsafe,
                          PayInFixture.safety(unsafe),
                          JournalEntryFixture.settlement(),
                          PayInFixture.PROCESSED_AT))
          .isInstanceOf(DomainRuleViolation.class);
    }
  }

  @Test
  void settlementRequiresExplicitConfirmedStateAndMatchingTimestamp() {
    var transfer = OnChainTransferFixture.transfer(12);
    assertThatThrownBy(
            () ->
                PayInFixture.awaiting()
                    .recordSettlement(
                        transfer,
                        PayInFixture.safety(transfer),
                        JournalEntryFixture.settlement(),
                        PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                PayInFixture.confirmed()
                    .recordSettlement(
                        transfer,
                        PayInFixture.safety(transfer),
                        JournalEntryFixture.settlement(),
                        PayInFixture.PROCESSED_AT.plusSeconds(1)))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void duplicateSettlementAndExpiryHaveNoFinancialOrHistoryEffects() {
    var transfer = OnChainTransferFixture.transfer(12);
    var settled = PayInFixture.settled();
    var replay =
        settled.recordSettlement(
            transfer,
            PayInFixture.safety(transfer),
            JournalEntryFixture.settlement(),
            PayInFixture.PROCESSED_AT);

    assertThat(replay.transitions()).isEmpty();
    assertThat(replay.journal()).isEmpty();
    assertThat(settled.expire(PayInFixture.EXPIRES_AT).transitions()).isEmpty();
    assertThatThrownBy(() -> settled.failPermanently(PayInFixture.PROCESSED_AT))
        .isInstanceOf(InvalidPayInTransition.class);
  }

  @Test
  void financialRehydrationRequiresExactReferencedEntries() {
    var snapshot = PayInFixture.settled().snapshot();
    var original = JournalEntryFixture.settlement();

    assertThatThrownBy(() -> PayIn.restore(snapshot)).isInstanceOf(LedgerInvariantViolation.class);
    assertThat(PayIn.restore(snapshot, Optional.of(original), Optional.empty()).snapshot())
        .isEqualTo(snapshot);
    var reversal = original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);
    var reversed =
        PayInFixture.settled()
            .recordReversal(
                PayInFixture.reorganized(OnChainTransferFixture.transfer(12)),
                original,
                reversal,
                PayInFixture.PROCESSED_AT)
            .payIn()
            .snapshot();
    assertThatThrownBy(() -> PayIn.restore(reversed, Optional.of(original), Optional.empty()))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThat(PayIn.restore(reversed, Optional.of(original), Optional.of(reversal)).snapshot())
        .isEqualTo(reversed);
  }

  @Test
  void unrelatedAddressCannotApplySettlementOrReversal() {
    var created = PayInFixture.created();
    var transfer = OnChainTransferFixture.transfer(12);
    var original = JournalEntryFixture.settlement();
    var reversal = original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);

    assertThatThrownBy(
            () ->
                created.recordSettlement(
                    transfer, PayInFixture.safety(transfer), original, PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                created.recordReversal(
                    PayInFixture.reorganized(transfer),
                    original,
                    reversal,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }
}
