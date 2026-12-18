package com.tumipay.model.payin;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.ledger.EntryKind;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record PayInChange(
    Optional<PayInSnapshot> before,
    PayIn payIn,
    List<PayInTransition> transitions,
    Optional<JournalEntry> journal) {

  public PayInChange {
    Objects.requireNonNull(before);
    Objects.requireNonNull(payIn);
    transitions = List.copyOf(transitions);
    Objects.requireNonNull(journal);
    if (transitions.size() > 4
        || (before.isPresent()
            && (!before.get().id().equals(payIn.id())
                || !before.get().terms().equals(payIn.terms())
                || !payIn.holdReasons().containsAll(before.get().holdReasons())))) {
      throw new DomainRuleViolation("Pay-in change must be bounded and preserve original terms");
    }
    long expected = before.map(PayInSnapshot::sequence).orElse(0L);
    Optional<PayInState> previous = before.map(PayInSnapshot::state);
    Instant previousTime = before.map(PayInSnapshot::changedAt).orElse(payIn.terms().createdAt());
    int financialEffects = 0;
    for (PayInTransition transition : transitions) {
      expected = Math.incrementExact(expected);
      if (transition.sequence() != expected
          || !transition.previous().equals(previous)
          || transition.changedAt().isBefore(previousTime)) {
        throw new DomainRuleViolation("Pay-in transition history must be contiguous");
      }
      previous = Optional.of(transition.state());
      previousTime = transition.changedAt();
      if (transition.financialEffect() != FinancialEffect.NONE) {
        financialEffects++;
      }
    }
    if (expected != payIn.sequence()
        || !previous.equals(Optional.of(payIn.state()))
        || financialEffects != (journal.isPresent() ? 1 : 0)) {
      throw new DomainRuleViolation("Final state, history and accounting effects do not agree");
    }
    if (!previousTime.equals(payIn.snapshot().changedAt())
        || (before.flatMap(PayInSnapshot::depositAddress).isPresent()
            && !before.orElseThrow().depositAddress().equals(payIn.snapshot().depositAddress()))) {
      throw new DomainRuleViolation("Change cannot rewrite transition time or assigned address");
    }
    Optional<TransferIdentity> earlierCandidate = before.flatMap(PayInSnapshot::candidate);
    if (earlierCandidate.isPresent()
        && payIn.snapshot().candidate().isPresent()
        && !earlierCandidate.equals(payIn.snapshot().candidate())
        && transitions.stream()
            .noneMatch(
                t ->
                    t.state() == PayInState.AWAITING_PAYMENT
                        && t.reason() == TransitionReason.TRANSFER_REORGANIZED)) {
      throw new DomainRuleViolation("An active candidate must be cleared before replacement");
    }
    if (!transitions.isEmpty()) {
      PayInTransition last = transitions.get(transitions.size() - 1);
      if (!payIn.holdReasons().containsAll(last.holdReasons())
          || !last.changedAt().equals(payIn.snapshot().changedAt())) {
        throw new DomainRuleViolation("Final transition must match the aggregate snapshot");
      }
    }
    validateAccounting(before, payIn, transitions, journal);
  }

  public boolean changesSnapshot() {
    return !before.equals(Optional.of(payIn.snapshot()));
  }

  public PayInChange andThen(PayInChange next) {
    if (!next.before.equals(Optional.of(payIn.snapshot()))
        || (journal.isPresent() && next.journal.isPresent())) {
      throw new DomainRuleViolation("Changes must share exact lineage and at most one journal");
    }
    List<PayInTransition> history = new ArrayList<>(transitions);
    history.addAll(next.transitions);
    return new PayInChange(
        before, next.payIn, history, next.journal.isPresent() ? next.journal : journal);
  }

  private static void validateAccounting(
      Optional<PayInSnapshot> before,
      PayIn payIn,
      List<PayInTransition> transitions,
      Optional<JournalEntry> journal) {
    Optional<SettlementReference> earlier = before.flatMap(PayInSnapshot::settlement);
    Optional<SettlementReference> current = payIn.snapshot().settlement();
    if (earlier.isPresent()
        && (current.isEmpty()
            || !earlier.get().entryId().equals(current.get().entryId())
            || !earlier.get().transfer().equals(current.get().transfer())
            || (earlier.get().reversalEntryId().isPresent()
                && !earlier.get().equals(current.get())))) {
      throw new DomainRuleViolation("Lifetime settlement and reversal references are immutable");
    }
    if (journal.isEmpty()) {
      if (!earlier.equals(current)) {
        throw new DomainRuleViolation("Accounting reference changes require their exact journal");
      }
      return;
    }
    JournalEntry entry = journal.get();
    SettlementReference reference =
        current.orElseThrow(
            () -> new DomainRuleViolation("Financial change requires a settlement reference"));
    FinancialEffect effect =
        entry.kind() == EntryKind.SETTLEMENT
            ? FinancialEffect.SETTLEMENT
            : FinancialEffect.REVERSAL;
    if (!entry.payInId().equals(payIn.id())
        || !entry.transfer().equals(reference.transfer())
        || !entry.merchantId().equals(payIn.terms().merchantId())
        || !entry.amount().equals(payIn.terms().expectedAmount())
        || !entry.deployment().sameDenominationAs(payIn.terms().asset().deployment())
        || transitions.stream()
                .filter(
                    t -> t.financialEffect() == effect && t.changedAt().equals(entry.recordedAt()))
                .count()
            != 1) {
      throw new DomainRuleViolation(
          "Journal must exactly match payment terms and financial history");
    }
    if (entry.kind() == EntryKind.SETTLEMENT) {
      if (earlier.isPresent()
          || !reference.entryId().equals(entry.id())
          || reference.reversalEntryId().isPresent()) {
        throw new DomainRuleViolation("Settlement must introduce its unique lifetime reference");
      }
    } else if (earlier.isEmpty()
        || earlier.get().reversalEntryId().isPresent()
        || !reference.reversalEntryId().equals(Optional.of(entry.id()))
        || !entry.reversesEntryId().equals(Optional.of(reference.entryId()))) {
      throw new DomainRuleViolation("Reversal must extend its existing unreversed settlement");
    }
  }
}
