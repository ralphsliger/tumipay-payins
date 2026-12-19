package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.fixture.PayInFixture;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.transfer.OnChainTransfer;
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
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayInChange settlement =
        PayInFixture.confirmed()
            .recordSettlement(
                transfer,
                PayInFixture.safety(transfer),
                JournalEntryFixture.settlement(),
                PayInFixture.PROCESSED_AT);
    JournalEntry original = JournalEntryFixture.settlement();
    JournalEntry forged =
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
    PayInChange creation = PayIn.create(JournalEntryFixture.PAY_IN_ID, PayInFixture.terms());
    PayInChange address =
        creation.payIn().attachAddress(PayInFixture.address(), PayInFixture.CREATED_AT);
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayInChange confirmation =
        address.payIn().observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);
    PayInChange settlement =
        confirmation
            .payIn()
            .recordSettlement(
                transfer,
                PayInFixture.safety(transfer),
                JournalEntryFixture.settlement(),
                PayInFixture.PROCESSED_AT);
    PayInChange bounded = creation.andThen(address).andThen(confirmation).andThen(settlement);
    OnChainTransfer extra = PayInFixture.additionalTransfer();
    PayInChange held =
        bounded.payIn().observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT);

    assertThat(bounded.transitions()).hasSize(4);
    assertThatThrownBy(() -> bounded.andThen(held)).isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void reasonOnlyUpdatesRemainPersistableWithoutFakeStateTransitions() {
    OnChainTransfer first = OnChainTransferFixture.transfer(1);
    OnChainTransfer extra = PayInFixture.additionalTransfer();
    PayIn detected =
        PayInFixture.awaiting()
            .observe(first, PayInFixture.safety(first), PayInFixture.PROCESSED_AT)
            .payIn();
    PayInChange held =
        detected.observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT);
    PayInChange conflict =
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
    PayInSnapshot original = PayInFixture.confirmed().snapshot();
    PayIn replaced =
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
                original.changedAt()),
            Optional.empty(),
            Optional.empty());
    assertThatThrownBy(
            () -> new PayInChange(Optional.of(original), replaced, List.of(), Optional.empty()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void exactReplayIsNeitherHistoryNorSnapshotChange() {
    PayInChange created = PayIn.create(JournalEntryFixture.PAY_IN_ID, PayInFixture.terms());
    PayIn awaiting = PayInFixture.awaiting();
    PayInChange replay = awaiting.attachAddress(PayInFixture.address(), PayInFixture.PROCESSED_AT);
    assertThat(created.changesSnapshot()).isTrue();
    assertThat(replay.changesSnapshot()).isFalse();
    assertThat(replay.transitions()).isEmpty();
    assertThat(replay.journal()).isEmpty();
  }

  @Test
  void accountingReferenceCannotBeInsertedOrRemovedWithoutJournal() {
    OnChainTransfer extra = PayInFixture.additionalTransfer();
    PayIn creditedHeld =
        PayInFixture.settled()
            .observe(extra, PayInFixture.safety(extra), PayInFixture.PROCESSED_AT)
            .payIn();
    PayInSnapshot snapshot = creditedHeld.snapshot();
    PayIn withoutCredit =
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
                snapshot.changedAt()),
            Optional.empty(),
            Optional.empty());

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
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayIn awaiting = PayInFixture.awaiting();
    PayInChange confirmed =
        awaiting.observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);
    PayInChange concurrent = awaiting.expire(PayInFixture.EXPIRES_AT);

    assertThatThrownBy(() -> confirmed.andThen(concurrent)).isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void historyIsDefensivelyCopiedAndCannotBeAltered() {
    PayInChange created = PayIn.create(JournalEntryFixture.PAY_IN_ID, PayInFixture.terms());
    List<PayInTransition> history = new ArrayList<>(created.transitions());
    PayInChange copy =
        new PayInChange(created.before(), created.payIn(), history, Optional.empty());
    history.clear();

    assertThat(copy.transitions()).hasSize(1);
    assertThatThrownBy(() -> copy.transitions().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void skippedHistorySequenceOrMissingAccountingEffectsAreRejected() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayInChange confirmed =
        PayInFixture.awaiting()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);
    PayInChange settlement =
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
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    JournalEntry original = JournalEntryFixture.settlement();
    PayInChange settlement =
        PayInFixture.confirmed()
            .recordSettlement(
                transfer, PayInFixture.safety(transfer), original, PayInFixture.PROCESSED_AT);
    PayInChange reversal =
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
    PayInSnapshot original = PayInFixture.confirmed().snapshot();
    Set<HoldReason> reasons = new HashSet<>(Set.of(HoldReason.MULTIPLE_TRANSFERS));
    PayIn held =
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
                original.changedAt()),
            Optional.empty(),
            Optional.empty());
    reasons.clear();
    assertThat(held.holdReasons()).isEqualTo(Set.of(HoldReason.MULTIPLE_TRANSFERS));
    assertThatThrownBy(() -> held.holdReasons().clear())
        .isInstanceOf(UnsupportedOperationException.class);
    PayIn released =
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
                original.changedAt()),
            Optional.empty(),
            Optional.empty());
    PayInTransition transition =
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
