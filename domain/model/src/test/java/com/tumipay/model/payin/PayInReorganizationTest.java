package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.fixture.PayInFixture;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferChange;
import com.tumipay.model.transfer.TransferFacts;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PayInReorganizationTest {

  @Test
  void terminalResetAndEligibleReplacementCanComposeWithoutDirectCandidateSwap() {
    OnChainTransfer original = OnChainTransferFixture.transfer(1);
    PayIn detected =
        PayInFixture.awaiting()
            .observe(original, PayInFixture.safety(original), PayInFixture.PROCESSED_AT)
            .payIn();
    PayInChange reset =
        detected.applyUncreditedReorganization(
            PayInFixture.reorganized(original), PayInFixture.PROCESSED_AT);
    OnChainTransfer replacement = PayInFixture.additionalTransfer();
    PayInChange observation =
        reset
            .payIn()
            .observe(replacement, PayInFixture.safety(replacement), PayInFixture.PROCESSED_AT);
    PayInChange composed = reset.andThen(observation);

    assertThat(composed.transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.AWAITING_PAYMENT, PayInState.CONFIRMED);
    assertThat(composed.payIn().snapshot().candidate()).contains(replacement.facts().identity());
  }

  @Test
  void uncreditedReorgResetsCandidateAndEmitsAwaitingThenExpiredAtomically() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(1);
    PayIn detected =
        PayInFixture.awaiting()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT)
            .payIn();
    PayInChange result =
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
    PayIn expired = PayInFixture.awaiting().expire(PayInFixture.EXPIRES_AT).payIn();
    PayInChange result =
        expired.applyUncreditedReorganization(
            PayInFixture.reorganized(OnChainTransferFixture.transfer(0)), PayInFixture.EXPIRES_AT);

    assertThat(result.transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.AWAITING_PAYMENT, PayInState.EXPIRED);
  }

  @Test
  void alreadyAwaitingResetDoesNotCreateFakeHistory() {
    PayInChange result =
        PayInFixture.awaiting()
            .applyUncreditedReorganization(
                PayInFixture.reorganized(OnChainTransferFixture.transfer(0)),
                PayInFixture.PROCESSED_AT);

    assertThat(result.transitions()).isEmpty();
    assertThat(result.payIn().state()).isEqualTo(PayInState.AWAITING_PAYMENT);
  }

  @Test
  void independentHoldSurvivesUncreditedReorgEvenAfterDeadline() {
    TransferFacts facts =
        OnChainTransferFixture.withAmount(OnChainTransferFixture.facts(), "99000000");
    OnChainTransfer transfer = OnChainTransfer.detected(facts, 12, OnChainTransferFixture.EVENT_AT);
    PayIn held =
        PayInFixture.awaiting()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT)
            .payIn();
    PayInChange result =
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
    OnChainTransfer original = OnChainTransferFixture.transfer(1);
    PayIn detected =
        PayInFixture.awaiting()
            .observe(original, PayInFixture.safety(original), PayInFixture.PROCESSED_AT)
            .payIn();
    TransferChange reorg = PayInFixture.reorganized(original);
    PayIn reset = detected.applyUncreditedReorganization(reorg, PayInFixture.PROCESSED_AT).payIn();
    OnChainTransfer replacement = PayInFixture.additionalTransfer();
    PayIn confirmed =
        reset
            .observe(replacement, PayInFixture.safety(replacement), PayInFixture.PROCESSED_AT)
            .payIn();
    TransferChange replay = new TransferChange(reorg.after(), reorg.after());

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
    PayIn settled = PayInFixture.settled();
    OnChainTransfer extra = PayInFixture.additionalTransfer();
    PayIn held =
        settled.observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT).payIn();
    PayInChange result =
        held.applyUncreditedReorganization(
            PayInFixture.reorganized(extra), PayInFixture.PROCESSED_AT);

    assertThat(result.journal()).isEmpty();
    assertThat(result.transitions()).isEmpty();
    assertThat(result.payIn().holdReasons()).isEqualTo(Set.of(HoldReason.MULTIPLE_TRANSFERS));
    assertThat(result.payIn().snapshot().settlement().orElseThrow().reversalEntryId()).isEmpty();
  }

  @Test
  void creditedReorgRequiresReversalAndRetainsLifetimeReference() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayIn settled = PayInFixture.settled();
    TransferChange reorg = PayInFixture.reorganized(transfer);
    JournalEntry original = JournalEntryFixture.settlement();
    JournalEntry reversal =
        original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);

    assertThatThrownBy(
            () -> settled.applyUncreditedReorganization(reorg, PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
    PayInChange result =
        settled.recordReversal(reorg, original, reversal, PayInFixture.PROCESSED_AT);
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
    OnChainTransfer extra = PayInFixture.additionalTransfer();
    PayIn held =
        PayInFixture.settled()
            .observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT)
            .payIn();
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    OnChainTransfer conflicting =
        transfer.updateConfirmations(
            OnChainTransferFixture.withAmount(transfer.facts(), "99000000"),
            12,
            transfer.lastEventAt().plusSeconds(1));
    TransferChange reorg = PayInFixture.reorganized(conflicting);
    JournalEntry original = JournalEntryFixture.settlement();
    JournalEntry reversal =
        original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);
    PayInChange result = held.recordReversal(reorg, original, reversal, PayInFixture.PROCESSED_AT);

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
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    TransferChange ambiguous =
        new TransferChange(
            transfer,
            transfer.reorganize(
                OnChainTransferFixture.withAmount(transfer.facts(), "99000000"),
                transfer.lastEventAt().plusSeconds(1)));
    PayIn settled = PayInFixture.settled();
    JournalEntry original = JournalEntryFixture.settlement();
    JournalEntry reversal =
        original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);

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
    JournalEntry original = JournalEntryFixture.settlement();
    JournalEntry reversal =
        original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT);
    PayIn held =
        PayInFixture.settled()
            .recordReversal(
                PayInFixture.reorganized(OnChainTransferFixture.transfer(12)),
                original,
                reversal,
                PayInFixture.PROCESSED_AT)
            .payIn();
    OnChainTransfer replacement = PayInFixture.additionalTransfer();
    JournalEntry replacementJournal =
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
