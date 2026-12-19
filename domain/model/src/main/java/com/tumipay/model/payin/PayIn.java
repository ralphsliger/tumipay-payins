package com.tumipay.model.payin;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.ledger.EntryKind;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.time.TimestampPrecision;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferChange;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class PayIn {

  private final PayInSnapshot snapshot;

  private PayIn(PayInSnapshot snapshot) {
    this.snapshot = Objects.requireNonNull(snapshot);
  }

  public static PayInChange create(UUID id, PayInTerms terms) {
    PayIn payIn =
        new PayIn(
            new PayInSnapshot(
                id,
                terms,
                PayInState.CREATED,
                Set.of(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                1,
                terms.createdAt()));
    PayInTransition transition =
        new PayInTransition(
            1,
            Optional.empty(),
            PayInState.CREATED,
            Set.of(),
            TransitionReason.CREATED,
            terms.createdAt(),
            FinancialEffect.NONE);
    return new PayInChange(Optional.empty(), payIn, List.of(transition), Optional.empty());
  }

  public static PayIn restore(
      PayInSnapshot snapshot, Optional<JournalEntry> original, Optional<JournalEntry> reversal) {
    Objects.requireNonNull(original);
    Objects.requireNonNull(reversal);
    PayIn payIn = new PayIn(snapshot);
    Optional<SettlementReference> reference = snapshot.settlement();
    if (reference.isPresent() != original.isPresent()
        || reference.flatMap(SettlementReference::reversalEntryId).isPresent()
            != reversal.isPresent()) {
      throw new LedgerInvariantViolation(
          "Financial rehydration requires referenced journal evidence");
    }
    if (original.isPresent()) {
      JournalEntry entry = original.get();
      payIn.requireSettlementTerms(entry, reference.orElseThrow().transfer());
      if (!reference.orElseThrow().entryId().equals(entry.id())
          || entry.recordedAt().isAfter(snapshot.changedAt())) {
        throw new LedgerInvariantViolation("Snapshot does not match its original settlement");
      }
      if (reversal.isPresent()
          && (!reversal.get().isExactReversalOf(entry)
              || !reference.orElseThrow().reversalEntryId().equals(Optional.of(reversal.get().id()))
              || reversal.get().recordedAt().isAfter(snapshot.changedAt()))) {
        throw new LedgerInvariantViolation("Snapshot does not match its exact journal reversal");
      }
    }
    return payIn;
  }

  public PayInChange attachAddress(DepositAddress address, Instant processedAt) {
    processedAt = requireTime(processedAt);
    Objects.requireNonNull(address);
    if (!address.payInId().equals(id())
        || !address.address().networkCode().equals(terms().asset().deployment().networkCode())) {
      throw new DomainRuleViolation("Address must belong to this pay-in and network");
    }
    if (snapshot.depositAddress().isPresent()) {
      if (!snapshot.depositAddress().get().equals(address)) {
        throw new DomainRuleViolation("Assigned deposit address is immutable");
      }
      return unchanged();
    }
    List<PayInState> path =
        state() == PayInState.CREATED
            ? List.of(isDue(processedAt) ? PayInState.EXPIRED : PayInState.AWAITING_PAYMENT)
            : List.<PayInState>of();
    return changed(
        Optional.of(address),
        snapshot.candidate(),
        snapshot.settlement(),
        holdReasons(),
        path,
        isDue(processedAt)
            ? TransitionReason.EXPIRED_WITHOUT_PAYMENT
            : TransitionReason.ADDRESS_ASSIGNED,
        processedAt,
        Optional.empty());
  }

  public PayInChange observe(OnChainTransfer transfer, PaymentSafety safety, Instant processedAt) {
    processedAt = requireTime(processedAt);
    requireOwnership(transfer.facts());
    safety.requireScope(id(), transfer.facts().identity(), terms().asset().deployment().id());
    if (transfer.hasConflictingFacts() || safety.status() == PaymentSafety.Status.CONFLICTED) {
      return quarantine(
          HoldReason.CONFLICTING_TRANSFER_FACTS, transfer.facts().identity(), processedAt);
    }
    if (transfer.isReorganized() || safety.status() == PaymentSafety.Status.REORGED) {
      return unchanged();
    }
    TransferIdentity identity = transfer.facts().identity();
    if (hasDifferentCandidate(identity)) {
      return quarantine(HoldReason.MULTIPLE_TRANSFERS, identity, processedAt);
    }
    Optional<HoldReason> anomaly = anomalyIn(transfer.facts());
    if (anomaly.isPresent()) {
      return quarantine(anomaly.get(), identity, processedAt);
    }
    if (state() == PayInState.FAILED) {
      return quarantine(HoldReason.PROCESSING_FAILED, identity, processedAt);
    }
    if (observationCannotAdvanceState()) {
      return unchanged();
    }
    return recordEligibleObservation(transfer, processedAt);
  }

  public PayInChange holdUnverifiableObservation(TransferIdentity identity, Instant processedAt) {
    processedAt = requireTime(processedAt);
    Objects.requireNonNull(identity);
    if (snapshot.depositAddress().isEmpty()
        || !identity.networkCode().equals(terms().asset().deployment().networkCode())) {
      throw new DomainRuleViolation("Observation must target this pay-in network and address");
    }
    return quarantine(HoldReason.INVALID_ASSET_NETWORK, identity, processedAt);
  }

  private PayInChange recordEligibleObservation(OnChainTransfer transfer, Instant processedAt) {
    boolean confirmed = transfer.isConfirmedBy(terms().asset().confirmationPolicy());
    PayInState target = confirmed ? PayInState.CONFIRMED : PayInState.DETECTED;
    return changed(
        snapshot.depositAddress(),
        Optional.of(transfer.facts().identity()),
        snapshot.settlement(),
        Set.of(),
        List.of(target),
        confirmed ? TransitionReason.CONFIRMATIONS_REACHED : TransitionReason.TRANSFER_DETECTED,
        processedAt,
        Optional.empty());
  }

  public PayInChange expire(Instant processedAt) {
    processedAt = requireTime(processedAt);
    if (!isDue(processedAt)
        || (state() != PayInState.CREATED && state() != PayInState.AWAITING_PAYMENT)) {
      return unchanged();
    }
    return changed(
        snapshot.depositAddress(),
        Optional.empty(),
        snapshot.settlement(),
        Set.of(),
        List.of(PayInState.EXPIRED),
        TransitionReason.EXPIRED_WITHOUT_PAYMENT,
        processedAt,
        Optional.empty());
  }

  public PayInChange failPermanently(Instant processedAt) {
    processedAt = requireTime(processedAt);
    if (state() == PayInState.FAILED) {
      return unchanged();
    }
    return changed(
        snapshot.depositAddress(),
        snapshot.candidate(),
        snapshot.settlement(),
        holdReasons(),
        List.of(PayInState.FAILED),
        TransitionReason.PROCESSING_FAILED,
        processedAt,
        Optional.empty());
  }

  public PayInChange recordSettlement(
      OnChainTransfer transfer, PaymentSafety safety, JournalEntry entry, Instant processedAt) {
    processedAt = requireTime(processedAt);
    requireOwnership(transfer.facts());
    safety.requireScope(id(), transfer.facts().identity(), terms().asset().deployment().id());
    requireSettlementJournal(entry, transfer.facts());
    if (snapshot.settlement().isPresent()) {
      if (!snapshot.settlement().get().transfer().equals(transfer.facts().identity())) {
        throw new DomainRuleViolation("Pay-in has a lifetime settlement for another transfer");
      }
      return unchanged();
    }
    if (state() != PayInState.CONFIRMED
        || !snapshot.candidate().equals(Optional.of(transfer.facts().identity()))
        || safety.status() != PaymentSafety.Status.CLEAR
        || !transfer.isConfirmedBy(terms().asset().confirmationPolicy())
        || anomalyIn(transfer.facts()).isPresent()) {
      throw new DomainRuleViolation(
          "Settlement requires a single confirmed eligible safe transfer");
    }
    if (!entry.recordedAt().equals(processedAt)) {
      throw new LedgerInvariantViolation("Settlement journal and transition must share their time");
    }
    SettlementReference reference =
        new SettlementReference(entry.id(), entry.transfer(), Optional.empty());
    return changed(
        snapshot.depositAddress(),
        snapshot.candidate(),
        Optional.of(reference),
        Set.of(),
        List.of(PayInState.SETTLED),
        TransitionReason.SETTLEMENT_POSTED,
        processedAt,
        Optional.of(entry));
  }

  public PayInChange applyUncreditedReorganization(TransferChange change, Instant processedAt) {
    processedAt = requireTime(processedAt);
    OnChainTransfer transfer = change.after();
    requireOwnership(transfer.facts());
    if (!change.becameReorganized()) {
      return transfer.hasConflictingFacts() && !change.before().hasConflictingFacts()
          ? quarantine(
              HoldReason.CONFLICTING_TRANSFER_FACTS, transfer.facts().identity(), processedAt)
          : unchanged();
    }
    if (snapshot.settlement().isPresent()) {
      if (snapshot.settlement().get().transfer().equals(transfer.facts().identity())) {
        throw new DomainRuleViolation("Credited reorganization requires an exact journal reversal");
      }
      return unchanged();
    }
    if (state() == PayInState.FAILED || hasDifferentCandidate(transfer.facts().identity())) {
      return unchanged();
    }
    List<PayInState> path = new ArrayList<>();
    path.add(PayInState.AWAITING_PAYMENT);
    if (!holdReasons().isEmpty()) {
      path.add(PayInState.ON_HOLD);
    } else if (isDue(processedAt)) {
      path.add(PayInState.EXPIRED);
    }
    return changed(
        snapshot.depositAddress(),
        Optional.empty(),
        Optional.empty(),
        holdReasons(),
        path,
        TransitionReason.TRANSFER_REORGANIZED,
        processedAt,
        Optional.empty());
  }

  public PayInChange recordReversal(
      TransferChange change, JournalEntry original, JournalEntry reversal, Instant processedAt) {
    processedAt = requireTime(processedAt);
    TransferFacts facts = change.after().facts();
    requireOwnership(facts);
    requireSettlementJournal(original, facts);
    SettlementReference reference =
        snapshot
            .settlement()
            .orElseThrow(() -> new DomainRuleViolation("Reversal requires a prior settlement"));
    if (!change.after().isReorganized()
        || !reference.entryId().equals(original.id())
        || !reference.transfer().equals(facts.identity())
        || !reversal.isExactReversalOf(original)) {
      throw new LedgerInvariantViolation(
          "Reversal requires the matching authoritative reorganization");
    }
    if (reference.reversalEntryId().isPresent()) {
      return unchanged();
    }
    if (!reversal.recordedAt().equals(processedAt)) {
      throw new LedgerInvariantViolation("Reversal journal and transition must share their time");
    }
    Set<HoldReason> reasons = reasonsIncluding(HoldReason.REORGANIZED);
    return changed(
        snapshot.depositAddress(),
        snapshot.candidate(),
        Optional.of(reference.reversedBy(reversal.id())),
        reasons,
        List.of(PayInState.ON_HOLD),
        TransitionReason.SETTLEMENT_REVERSED,
        processedAt,
        Optional.of(reversal));
  }

  public boolean awaitsSettlementOf(TransferIdentity identity) {
    return state() == PayInState.CONFIRMED
        && snapshot.settlement().isEmpty()
        && snapshot.candidate().equals(Optional.of(identity));
  }

  public boolean isCreditedBy(TransferIdentity identity) {
    return snapshot
        .settlement()
        .filter(reference -> reference.transfer().equals(identity))
        .filter(reference -> reference.reversalEntryId().isEmpty())
        .isPresent();
  }

  public UUID id() {
    return snapshot.id();
  }

  public PayInTerms terms() {
    return snapshot.terms();
  }

  public PayInState state() {
    return snapshot.state();
  }

  public Set<HoldReason> holdReasons() {
    return snapshot.holdReasons();
  }

  public long sequence() {
    return snapshot.sequence();
  }

  public PayInSnapshot snapshot() {
    return snapshot;
  }

  private PayInChange quarantine(
      HoldReason reason, TransferIdentity identity, Instant processedAt) {
    Set<HoldReason> reasons = reasonsIncluding(reason);
    if (state() == PayInState.FAILED) {
      reasons.add(HoldReason.PROCESSING_FAILED);
    }
    return changed(
        snapshot.depositAddress(),
        snapshot.candidate().or(() -> Optional.of(identity)),
        snapshot.settlement(),
        reasons,
        state() == PayInState.ON_HOLD ? List.of() : List.of(PayInState.ON_HOLD),
        TransitionReason.QUARANTINED,
        processedAt,
        Optional.empty());
  }

  private Set<HoldReason> reasonsIncluding(HoldReason reason) {
    Set<HoldReason> reasons = EnumSet.noneOf(HoldReason.class);
    reasons.addAll(holdReasons());
    reasons.add(reason);
    return reasons;
  }

  private boolean hasDifferentCandidate(TransferIdentity identity) {
    return snapshot.candidate().isPresent() && !snapshot.candidate().get().equals(identity);
  }

  private boolean observationCannotAdvanceState() {
    return state() == PayInState.ON_HOLD
        || snapshot.settlement().isPresent()
        || state() == PayInState.CONFIRMED;
  }

  private Optional<HoldReason> anomalyIn(TransferFacts facts) {
    if (!terms().asset().deployment().sameDenominationAs(facts.deployment())) {
      return Optional.of(HoldReason.INVALID_ASSET_NETWORK);
    }
    if (facts.occurredAt().isBefore(terms().createdAt())) {
      return Optional.of(HoldReason.BEFORE_CREATION);
    }
    if (!facts.occurredAt().isBefore(terms().expiresAt())) {
      return Optional.of(HoldReason.LATE_PAYMENT);
    }
    int comparison = facts.amount().compareTo(terms().expectedAmount());
    if (comparison != 0) {
      return Optional.of(comparison < 0 ? HoldReason.UNDERPAYMENT : HoldReason.OVERPAYMENT);
    }
    return Optional.empty();
  }

  private void requireSettlementJournal(JournalEntry entry, TransferFacts facts) {
    requireSettlementTerms(entry, facts.identity());
    if (!entry.deployment().sameDenominationAs(facts.deployment())
        || !entry.amount().equals(facts.amount())) {
      throw new LedgerInvariantViolation("Settlement journal must exactly match transfer facts");
    }
  }

  private void requireSettlementTerms(JournalEntry entry, TransferIdentity identity) {
    if (entry.kind() != EntryKind.SETTLEMENT
        || !journalMatchesTerms(entry, identity)
        || entry.recordedAt().isBefore(terms().createdAt())) {
      throw new LedgerInvariantViolation(
          "Settlement journal must exactly match order terms and transfer identity");
    }
  }

  boolean journalMatchesTerms(JournalEntry entry, TransferIdentity transfer) {
    return entry.payInId().equals(id())
        && entry.transfer().equals(transfer)
        && entry.merchantId().equals(terms().merchantId())
        && entry.deployment().sameDenominationAs(terms().asset().deployment())
        && entry.amount().equals(terms().expectedAmount());
  }

  private void requireOwnership(TransferFacts facts) {
    if (snapshot.depositAddress().isEmpty()
        || !snapshot.depositAddress().get().address().equals(facts.destination())) {
      throw new DomainRuleViolation("Transfer does not belong to the assigned deposit address");
    }
  }

  private Instant requireTime(Instant processedAt) {
    Instant canonical = TimestampPrecision.canonical(processedAt);
    if (canonical.isBefore(snapshot.changedAt())) {
      throw new DomainRuleViolation("Pay-in changes cannot predate its latest transition");
    }
    return canonical;
  }

  private boolean isDue(Instant processedAt) {
    return !processedAt.isBefore(terms().expiresAt());
  }

  private PayInChange unchanged() {
    return new PayInChange(Optional.of(snapshot), this, List.of(), Optional.empty());
  }

  private PayInChange changed(
      Optional<DepositAddress> address,
      Optional<TransferIdentity> candidate,
      Optional<SettlementReference> settlement,
      Set<HoldReason> reasons,
      List<PayInState> path,
      TransitionReason reason,
      Instant processedAt,
      Optional<JournalEntry> journal) {
    List<PayInTransition> transitions = new ArrayList<>();
    PayInState previous = state();
    long sequence = sequence();
    for (int index = 0; index < path.size(); index++) {
      PayInState next = path.get(index);
      FinancialEffect effect =
          journal.isEmpty() || index != path.size() - 1
              ? FinancialEffect.NONE
              : journal.get().kind() == EntryKind.SETTLEMENT
                  ? FinancialEffect.SETTLEMENT
                  : FinancialEffect.REVERSAL;
      if (previous == next && effect == FinancialEffect.NONE) {
        continue;
      }
      sequence = Math.incrementExact(sequence);
      transitions.add(
          new PayInTransition(
              sequence,
              Optional.of(previous),
              next,
              next == PayInState.ON_HOLD ? reasons : Set.of(),
              reason,
              processedAt,
              effect));
      previous = next;
    }
    PayInSnapshot updated =
        new PayInSnapshot(
            id(),
            terms(),
            previous,
            reasons,
            address,
            candidate,
            settlement,
            sequence,
            transitions.isEmpty() ? snapshot.changedAt() : processedAt);
    return new PayInChange(Optional.of(snapshot), new PayIn(updated), transitions, journal);
  }
}
