package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.fixture.PayInFixture;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferChange;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PayInReorganizationTest {

  @Test
  void terminalResetAndEligibleReplacementCanComposeWithoutDirectCandidateSwap() {
    var original = OnChainTransferFixture.transfer(1);
    var detected =
        PayInFixture.awaiting()
            .observe(original, PayInFixture.safety(original), PayInFixture.PROCESSED_AT)
            .payIn();
    var reset =
        detected.applyUncreditedReorganization(
            PayInFixture.reorganized(original), PayInFixture.PROCESSED_AT);
    var replacement = PayInFixture.additionalTransfer();
    var observation =
        reset
            .payIn()
            .observe(replacement, PayInFixture.safety(replacement), PayInFixture.PROCESSED_AT);
    var composed = reset.andThen(observation);

    assertThat(composed.transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.AWAITING_PAYMENT, PayInState.CONFIRMED);
    assertThat(composed.payIn().snapshot().candidate()).contains(replacement.facts().identity());
  }

  @Test
  void uncreditedReorgResetsCandidateAndEmitsAwaitingThenExpiredAtomically() {
    var transfer = OnChainTransferFixture.transfer(1);
    var detected =
        PayInFixture.awaiting()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT)
            .payIn();
    var result =
        detected.applyUncreditedReorganization(
            PayInFixture.reorganized(transfer), PayInFixture.EXPIRES_AT);

    assertThat(result.transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.AWAITING_PAYMENT, PayInState.EXPIRED);
    assertThat(result.transitions()).extracting(PayInTransition::sequence).containsExactly(4L, 5L);
    assertThat(result.payIn().snapshot().candidate()).isEmpty();
    assertThat(result.journal()).isEmpty();
  }

  @Test
  void firstReorgBeforeDetectionStillProducesExpiredResetSequence() {
    var expired = PayInFixture.awaiting().expire(PayInFixture.EXPIRES_AT).payIn();
    var result =
        expired.applyUncreditedReorganization(
            PayInFixture.reorganized(OnChainTransferFixture.transfer(0)), PayInFixture.EXPIRES_AT);

    assertThat(result.transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.AWAITING_PAYMENT, PayInState.EXPIRED);
  }

  @Test
  void alreadyAwaitingResetDoesNotCreateFakeHistory() {
    var result =
        PayInFixture.awaiting()
            .applyUncreditedReorganization(
                PayInFixture.reorganized(OnChainTransferFixture.transfer(0)),
                PayInFixture.PROCESSED_AT);

    assertThat(result.transitions()).isEmpty();
    assertThat(result.payIn().state()).isEqualTo(PayInState.AWAITING_PAYMENT);
  }

  @Test
  void independentHoldSurvivesUncreditedReorgEvenAfterDeadline() {
    var facts = OnChainTransferFixture.withAmount(OnChainTransferFixture.facts(), "99000000");
    var transfer = OnChainTransfer.detected(facts, 12, OnChainTransferFixture.EVENT_AT);
    var held =
        PayInFixture.awaiting()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT)
            .payIn();
    var result =
        held.applyUncreditedReorganization(
            PayInFixture.reorganized(transfer), PayInFixture.EXPIRES_AT);

    assertThat(result.transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.AWAITING_PAYMENT, PayInState.ON_HOLD);
    assertThat(result.payIn().holdReasons()).isEqualTo(Set.of(HoldReason.UNDERPAYMENT));
    assertThat(result.payIn().snapshot().candidate()).isEmpty();
  }

  @Test
  void replacementIsEligibleButUnrelatedOrDuplicateOldReorgCannotResetIt() {
    var original = OnChainTransferFixture.transfer(1);
    var detected =
        PayInFixture.awaiting()
            .observe(original, PayInFixture.safety(original), PayInFixture.PROCESSED_AT)
            .payIn();
    var reorg = PayInFixture.reorganized(original);
    var reset = detected.applyUncreditedReorganization(reorg, PayInFixture.PROCESSED_AT).payIn();
    var replacement = PayInFixture.additionalTransfer();
    var confirmed =
        reset
            .observe(replacement, PayInFixture.safety(replacement), PayInFixture.PROCESSED_AT)
            .payIn();
    var replay = new TransferChange(reorg.after(), reorg.after());

    assertThat(confirmed.state()).isEqualTo(PayInState.CONFIRMED);
    assertThat(
            confirmed
                .applyUncreditedReorganization(replay, PayInFixture.PROCESSED_AT)
                .transitions())
        .isEmpty();
    assertThat(
            confirmed.applyUncreditedReorganization(reorg, PayInFixture.PROCESSED_AT).transitions())
        .isEmpty();
    assertThat(
            confirmed
                .observe(
                    reorg.after(), PayInFixture.safety(reorg.after()), PayInFixture.PROCESSED_AT)
                .payIn()
                .snapshot()
                .candidate())
        .contains(replacement.facts().identity());
  }

  @Test
  void extraTransferNeverReversesValidCreditEvenWhenExtraReorgs() {
    var settled = PayInFixture.settled();
    var extra = PayInFixture.additionalTransfer();
    var held =
        settled.observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT).payIn();
    var result =
        held.applyUncreditedReorganization(
            PayInFixture.reorganized(extra), PayInFixture.PROCESSED_AT);

    assertThat(result.journal()).isEmpty();
    assertThat(result.transitions()).isEmpty();
    assertThat(result.payIn().holdReasons()).isEqualTo(Set.of(HoldReason.MULTIPLE_TRANSFERS));
    assertThat(result.payIn().snapshot().settlement().orElseThrow().reversalEntryId()).isEmpty();
  }

  @Test
  void creditedReorgRequiresReversalAndRetainsLifetimeReference() {
    var transfer = OnChainTransferFixture.transfer(12);
    var settled = PayInFixture.settled();
    var reorg = PayInFixture.reorganized(transfer);
    var original = JournalEntryFixture.settlement();
    var reversal = original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);

    assertThatThrownBy(
            () -> settled.applyUncreditedReorganization(reorg, PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
    var result = settled.recordReversal(reorg, original, reversal, PayInFixture.PROCESSED_AT);
    assertThat(result.journal()).contains(reversal);
    assertThat(result.payIn().state()).isEqualTo(PayInState.ON_HOLD);
    assertThat(result.payIn().snapshot().settlement().orElseThrow().entryId())
        .isEqualTo(original.id());
    assertThat(result.payIn().snapshot().settlement().orElseThrow().reversalEntryId())
        .contains(reversal.id());
    assertThat(result.transitions())
        .singleElement()
        .satisfies(
            transition ->
                assertThat(transition.financialEffect()).isEqualTo(FinancialEffect.REVERSAL));
    assertThat(
            result
                .payIn()
                .recordReversal(reorg, original, reversal, PayInFixture.PROCESSED_AT)
                .transitions())
        .isEmpty();
  }

  @Test
  void creditedReorgCompensatesWhileAlreadyHeldAndDespiteCanonicalConflict() {
    var extra = PayInFixture.additionalTransfer();
    var held =
        PayInFixture.settled()
            .observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT)
            .payIn();
    var transfer = OnChainTransferFixture.transfer(12);
    var conflicting =
        transfer.updateConfirmations(
            OnChainTransferFixture.withAmount(transfer.facts(), "99000000"),
            12,
            transfer.lastEventAt().plusSeconds(1));
    var reorg = PayInFixture.reorganized(conflicting);
    var original = JournalEntryFixture.settlement();
    var reversal = original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);
    var result = held.recordReversal(reorg, original, reversal, PayInFixture.PROCESSED_AT);

    assertThat(result.transitions())
        .singleElement()
        .satisfies(
            transition -> {
              assertThat(transition.previous()).contains(PayInState.ON_HOLD);
              assertThat(transition.state()).isEqualTo(PayInState.ON_HOLD);
              assertThat(transition.sequence()).isEqualTo(held.sequence() + 1);
              assertThat(transition.financialEffect()).isEqualTo(FinancialEffect.REVERSAL);
            });
    assertThat(result.payIn().holdReasons())
        .isEqualTo(Set.of(HoldReason.MULTIPLE_TRANSFERS, HoldReason.REORGANIZED));
  }

  @Test
  void mismatchingFactsReorgOnlyQuarantinesAndCannotReverseSettlement() {
    var transfer = OnChainTransferFixture.transfer(12);
    var ambiguous =
        new TransferChange(
            transfer,
            transfer.reorganize(
                OnChainTransferFixture.withAmount(transfer.facts(), "99000000"),
                transfer.lastEventAt().plusSeconds(1)));
    var settled = PayInFixture.settled();
    var original = JournalEntryFixture.settlement();
    var reversal = original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);

    assertThat(
            settled
                .applyUncreditedReorganization(ambiguous, PayInFixture.PROCESSED_AT)
                .payIn()
                .holdReasons())
        .isEqualTo(Set.of(HoldReason.CONFLICTING_TRANSFER_FACTS));
    assertThatThrownBy(
            () -> settled.recordReversal(ambiguous, original, reversal, PayInFixture.PROCESSED_AT))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void reversalNeverPermitsAutomaticResettlementWithReplacement() {
    var original = JournalEntryFixture.settlement();
    var reversal = original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);
    var held =
        PayInFixture.settled()
            .recordReversal(
                PayInFixture.reorganized(OnChainTransferFixture.transfer(12)),
                original,
                reversal,
                PayInFixture.PROCESSED_AT)
            .payIn();
    var replacement = PayInFixture.additionalTransfer();
    var replacementJournal =
        com.tumipay.model.ledger.JournalEntry.settlement(
            original.id(),
            original.payInId(),
            replacement.facts().identity(),
            original.amount(),
            original.postings(),
            original.recordedAt());

    assertThat(
            held.observe(replacement, PayInFixture.safety(replacement), PayInFixture.PROCESSED_AT)
                .payIn()
                .state())
        .isEqualTo(PayInState.ON_HOLD);
    assertThatThrownBy(
            () ->
                held.recordSettlement(
                    replacement,
                    PayInFixture.safety(replacement),
                    replacementJournal,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }
}
