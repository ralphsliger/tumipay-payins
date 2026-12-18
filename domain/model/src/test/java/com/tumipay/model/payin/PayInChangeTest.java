package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.fixture.PayInFixture;
import com.tumipay.model.ledger.JournalEntry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PayInChangeTest {

  @Test
  void journalWithAnotherIdentityCannotReplaceAccountingEffect() {
    var transfer = OnChainTransferFixture.transfer(12);
    var settlement =
        PayInFixture.confirmed()
            .recordSettlement(
                transfer,
                PayInFixture.safety(transfer),
                JournalEntryFixture.settlement(),
                PayInFixture.PROCESSED_AT);
    var original = JournalEntryFixture.settlement();
    var forged =
        JournalEntry.settlement(
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            original.payInId(),
            original.transfer(),
            original.amount(),
            original.postings(),
            original.recordedAt());

    assertThatThrownBy(
            () ->
                new PayInChange(
                    settlement.before(),
                    settlement.payIn(),
                    settlement.transitions(),
                    Optional.of(forged)))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void changesAreBoundedEvenWhenEveryIndividualTransitionIsValid() {
    var creation = PayIn.create(JournalEntryFixture.PAY_IN_ID, PayInFixture.terms());
    var address = creation.payIn().attachAddress(PayInFixture.address(), PayInFixture.CREATED_AT);
    var transfer = OnChainTransferFixture.transfer(12);
    var confirmation =
        address.payIn().observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);
    var settlement =
        confirmation
            .payIn()
            .recordSettlement(
                transfer,
                PayInFixture.safety(transfer),
                JournalEntryFixture.settlement(),
                PayInFixture.PROCESSED_AT);
    var bounded = creation.andThen(address).andThen(confirmation).andThen(settlement);
    var extra = PayInFixture.additionalTransfer();
    var held =
        bounded.payIn().observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT);

    assertThat(bounded.transitions()).hasSize(4);
    assertThatThrownBy(() -> bounded.andThen(held)).isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void reasonOnlyUpdatesRemainPersistableWithoutFakeStateTransitions() {
    var first = OnChainTransferFixture.transfer(1);
    var extra = PayInFixture.additionalTransfer();
    var detected =
        PayInFixture.awaiting()
            .observe(first, PayInFixture.safety(first), PayInFixture.PROCESSED_AT)
            .payIn();
    var held = detected.observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT);
    var conflict =
        held.payIn()
            .observe(
                first,
                PayInFixture.safety(first, PaymentSafety.Status.CONFLICTED),
                PayInFixture.PROCESSED_AT);

    assertThat(conflict.transitions()).isEmpty();
    assertThat(conflict.changesSnapshot()).isTrue();
    assertThat(conflict.payIn().sequence()).isEqualTo(held.payIn().sequence());
    assertThat(conflict.payIn().holdReasons())
        .isEqualTo(Set.of(HoldReason.MULTIPLE_TRANSFERS, HoldReason.CONFLICTING_TRANSFER_FACTS));
    assertThat(held.andThen(conflict).transitions()).hasSize(1);
  }

  @Test
  void candidateCannotBeReplacedWithoutTerminalReset() {
    var original = PayInFixture.confirmed().snapshot();
    var replaced =
        PayIn.restore(
            new PayInSnapshot(
                original.id(),
                original.terms(),
                original.state(),
                original.holdReasons(),
                original.depositAddress(),
                Optional.of(PayInFixture.additionalTransfer().facts().identity()),
                Optional.empty(),
                original.sequence(),
                original.changedAt()));
    assertThatThrownBy(
            () -> new PayInChange(Optional.of(original), replaced, List.of(), Optional.empty()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void exactReplayIsNeitherHistoryNorSnapshotChange() {
    var created = PayIn.create(JournalEntryFixture.PAY_IN_ID, PayInFixture.terms());
    var awaiting = PayInFixture.awaiting();
    var replay = awaiting.attachAddress(PayInFixture.address(), PayInFixture.PROCESSED_AT);
    assertThat(created.changesSnapshot()).isTrue();
    assertThat(replay.changesSnapshot()).isFalse();
    assertThat(replay.transitions()).isEmpty();
    assertThat(replay.journal()).isEmpty();
  }

  @Test
  void accountingReferenceCannotBeInsertedOrRemovedWithoutJournal() {
    var extra = PayInFixture.additionalTransfer();
    var creditedHeld =
        PayInFixture.settled()
            .observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT)
            .payIn();
    var snapshot = creditedHeld.snapshot();
    var withoutCredit =
        PayIn.restore(
            new PayInSnapshot(
                snapshot.id(),
                snapshot.terms(),
                snapshot.state(),
                snapshot.holdReasons(),
                snapshot.depositAddress(),
                snapshot.candidate(),
                Optional.empty(),
                snapshot.sequence(),
                snapshot.changedAt()));

    assertThatThrownBy(
            () ->
                new PayInChange(Optional.of(snapshot), withoutCredit, List.of(), Optional.empty()))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                new PayInChange(
                    Optional.of(withoutCredit.snapshot()),
                    creditedHeld,
                    List.of(),
                    Optional.empty()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void compositionRequiresExactLineageNotJustMatchingSequence() {
    var transfer = OnChainTransferFixture.transfer(12);
    var awaiting = PayInFixture.awaiting();
    var confirmed =
        awaiting.observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);
    var concurrent = awaiting.expire(PayInFixture.EXPIRES_AT);

    assertThatThrownBy(() -> confirmed.andThen(concurrent)).isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void historyIsDefensivelyCopiedAndCannotBeAltered() {
    var created = PayIn.create(JournalEntryFixture.PAY_IN_ID, PayInFixture.terms());
    var history = new ArrayList<>(created.transitions());
    var copy = new PayInChange(created.before(), created.payIn(), history, Optional.empty());
    history.clear();

    assertThat(copy.transitions()).hasSize(1);
    assertThatThrownBy(() -> copy.transitions().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void skippedHistorySequenceOrMissingAccountingEffectsAreRejected() {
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

    assertThatThrownBy(
            () ->
                new PayInChange(
                    confirmed.before(),
                    settlement.payIn(),
                    settlement.transitions(),
                    settlement.journal()))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                new PayInChange(
                    settlement.before(),
                    settlement.payIn(),
                    settlement.transitions(),
                    Optional.empty()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void oneChangeCannotContainSettlementAndReversalTogether() {
    var transfer = OnChainTransferFixture.transfer(12);
    var original = JournalEntryFixture.settlement();
    var settlement =
        PayInFixture.confirmed()
            .recordSettlement(
                transfer, PayInFixture.safety(transfer), original, PayInFixture.PROCESSED_AT);
    var reversal =
        settlement
            .payIn()
            .recordReversal(
                PayInFixture.reorganized(transfer),
                original,
                original.reverse(JournalEntryFixture.REVERSAL_ID, PayInFixture.PROCESSED_AT),
                PayInFixture.PROCESSED_AT);

    assertThatThrownBy(() -> settlement.andThen(reversal)).isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void aggregateReasonsAreDefensivelyCopiedAndIndependentReasonsCannotBeRemoved() {
    var original = PayInFixture.confirmed().snapshot();
    var reasons = new HashSet<>(Set.of(HoldReason.MULTIPLE_TRANSFERS));
    var held =
        PayIn.restore(
            new PayInSnapshot(
                original.id(),
                original.terms(),
                PayInState.ON_HOLD,
                reasons,
                original.depositAddress(),
                original.candidate(),
                Optional.empty(),
                original.sequence() + 1,
                original.changedAt()));
    reasons.clear();
    assertThat(held.holdReasons()).isEqualTo(Set.of(HoldReason.MULTIPLE_TRANSFERS));
    assertThatThrownBy(() -> held.holdReasons().clear())
        .isInstanceOf(UnsupportedOperationException.class);
    var released =
        PayIn.restore(
            new PayInSnapshot(
                original.id(),
                original.terms(),
                PayInState.AWAITING_PAYMENT,
                Set.of(),
                original.depositAddress(),
                Optional.empty(),
                Optional.empty(),
                held.sequence() + 1,
                original.changedAt()));
    var transition =
        new PayInTransition(
            released.sequence(),
            Optional.of(PayInState.ON_HOLD),
            PayInState.AWAITING_PAYMENT,
            Set.of(),
            TransitionReason.TRANSFER_REORGANIZED,
            original.changedAt(),
            FinancialEffect.NONE);

    assertThatThrownBy(
            () ->
                new PayInChange(
                    Optional.of(held.snapshot()), released, List.of(transition), Optional.empty()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void sameStateNonfinancialTransitionIsNotInvented() {
    assertThatThrownBy(
            () ->
                new PayInTransition(
                    5,
                    Optional.of(PayInState.ON_HOLD),
                    PayInState.ON_HOLD,
                    Set.of(HoldReason.MULTIPLE_TRANSFERS),
                    TransitionReason.QUARANTINED,
                    PayInFixture.PROCESSED_AT,
                    FinancialEffect.NONE))
        .isInstanceOf(InvalidPayInTransition.class);
  }
}
