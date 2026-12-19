package com.tumipay.usecase.processcustodyevents;

import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.EventDisposition;
import com.tumipay.model.custodyevent.EventFold;
import com.tumipay.model.custodyevent.EventLease;
import com.tumipay.model.custodyevent.FoldOutcome;
import com.tumipay.model.custodyevent.TransferGuard;
import com.tumipay.model.custodyevent.gateways.CustodyEventWork;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.ledger.SettlementAccounts;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.payin.PaymentSafety;
import com.tumipay.model.time.TimestampPrecision;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferChange;
import com.tumipay.model.transfer.TransferFacts;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public final class ProcessCustodyEventsUseCase {

  private final CustodyEventWork work;
  private final Clock clock;
  private final int batchSize;
  private final int maximumAttempts;
  private final Supplier<UUID> entryIds;

  public ProcessCustodyEventsUseCase(
      CustodyEventWork work,
      Clock clock,
      int batchSize,
      int maximumAttempts,
      Supplier<UUID> entryIds) {
    if (batchSize < 1 || batchSize > 100 || maximumAttempts < 1) {
      throw new IllegalArgumentException("Event processing bounds must be positive and bounded");
    }
    this.work = work;
    this.clock = clock;
    this.batchSize = batchSize;
    this.maximumAttempts = maximumAttempts;
    this.entryIds = entryIds;
  }

  public int processDue() {
    work.exhaustAbandoned();
    List<EventLease> leases = work.claimDue(batchSize);
    for (EventLease lease : leases) {
      try {
        work.fold(lease, this::decide);
      } catch (DomainRuleViolation exception) {
        work.reschedule(lease, "DOMAIN_RULE_VIOLATION");
      } catch (LedgerInvariantViolation exception) {
        work.reschedule(lease, "LEDGER_INVARIANT_VIOLATION");
      }
    }
    return leases.size();
  }

  public FoldOutcome decide(EventFold fold) {
    if (fold.guard().isEmpty()) {
      return FoldOutcome.without(EventDisposition.INVALID_DEPLOYMENT);
    }
    if (fold.owner().isEmpty()) {
      return FoldOutcome.without(
          fold.lease().attempts() >= maximumAttempts
              ? EventDisposition.UNKNOWN_ADDRESS
              : EventDisposition.AWAITING_ADDRESS);
    }
    PayIn owner = fold.owner().get();
    TransferGuard guard = fold.guard().get();
    Instant now = TimestampPrecision.canonical(clock.instant());
    if (guard.originalFacts().isEmpty() || fold.deployment().isEmpty()) {
      return new FoldOutcome(
          EventDisposition.INVALID_DEPLOYMENT,
          Optional.empty(),
          Optional.of(owner.holdUnverifiableObservation(guard.identity(), now)));
    }
    TransferFacts original = guard.originalFacts().get();
    TransferFacts observed = fold.event().factsFor(fold.deployment().get());
    TransferChange change = observe(fold.projection(), fold.event(), original, observed);
    PaymentSafety safety = safetyOf(owner, guard, fold.otherObservationsUnresolved());
    PayInChange payInChange =
        change.becameReorganized()
            ? reorganize(owner, change, fold, now)
            : settleWhenEligible(
                owner.observe(change.after(), safety, now), change.after(), safety, fold, now);
    return new FoldOutcome(
        EventDisposition.APPLIED, Optional.of(change.after()), Optional.of(payInChange));
  }

  private PayInChange reorganize(PayIn owner, TransferChange change, EventFold fold, Instant now) {
    if (!owner.isCreditedBy(change.after().facts().identity())) {
      return owner.applyUncreditedReorganization(change, now);
    }
    JournalEntry original =
        fold.settlement()
            .orElseThrow(
                () -> new LedgerInvariantViolation("Credited order requires its settlement entry"));
    return owner.recordReversal(change, original, original.reverse(entryIds.get(), now), now);
  }

  private PayInChange settleWhenEligible(
      PayInChange observed,
      OnChainTransfer transfer,
      PaymentSafety safety,
      EventFold fold,
      Instant now) {
    PayIn current = observed.payIn();
    if (!current.awaitsSettlementOf(transfer.facts().identity())
        || safety.status() != PaymentSafety.Status.CLEAR) {
      return observed;
    }
    SettlementAccounts accounts =
        fold.accounts()
            .orElseThrow(
                () -> new LedgerInvariantViolation("Settlement requires provisioned accounts"));
    JournalEntry entry =
        JournalEntry.settle(entryIds.get(), current.id(), transfer.facts(), accounts, now);
    return observed.andThen(current.recordSettlement(transfer, safety, entry, now));
  }

  private static TransferChange observe(
      Optional<OnChainTransfer> projection,
      CustodyEvent event,
      TransferFacts original,
      TransferFacts observed) {
    OnChainTransfer before = projection.orElseGet(() -> firstProjection(event, original, observed));
    OnChainTransfer after =
        event.isReorganization()
            ? before.reorganize(observed, event.eventAt())
            : before.updateConfirmations(observed, event.confirmations(), event.eventAt());
    return new TransferChange(before, after);
  }

  private static OnChainTransfer firstProjection(
      CustodyEvent event, TransferFacts original, TransferFacts observed) {
    if (!original.matches(observed)) {
      return OnChainTransfer.detected(original, 0, original.occurredAt());
    }
    return OnChainTransfer.detected(original, event.confirmations(), event.eventAt());
  }

  private static PaymentSafety safetyOf(
      PayIn owner, TransferGuard guard, boolean otherObservationsUnresolved) {
    PaymentSafety.Status status = PaymentSafety.Status.CLEAR;
    if (guard.conflicting()) {
      status = PaymentSafety.Status.CONFLICTED;
    } else if (guard.reorganized()) {
      status = PaymentSafety.Status.REORGED;
    } else if (otherObservationsUnresolved) {
      status = PaymentSafety.Status.PENDING_OBSERVATIONS;
    }
    return new PaymentSafety(
        owner.id(), guard.identity(), owner.terms().asset().deployment().id(), status);
  }
}
