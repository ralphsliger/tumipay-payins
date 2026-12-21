package com.tumipay.model.transfer;

import com.tumipay.model.asset.ConfirmationPolicy;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.time.TimestampPrecision;
import java.time.Instant;
import java.util.Objects;

public final class OnChainTransfer {

  private final TransferFacts facts;
  private final int confirmations;
  private final Instant lastEventAt;
  private final boolean reorganized;
  private final boolean conflicting;

  private OnChainTransfer(
      TransferFacts facts,
      int confirmations,
      Instant lastEventAt,
      boolean reorganized,
      boolean conflicting) {
    this.facts = facts;
    this.confirmations = confirmations;
    this.lastEventAt = lastEventAt;
    this.reorganized = reorganized;
    this.conflicting = conflicting;
  }

  public static OnChainTransfer detected(TransferFacts facts, int confirmations, Instant eventAt) {
    eventAt = TimestampPrecision.canonical(eventAt);
    validateObservation(facts, confirmations, eventAt);
    return new OnChainTransfer(facts, confirmations, eventAt, false, false);
  }

  public static OnChainTransfer restore(
      TransferFacts facts,
      int confirmations,
      Instant lastEventAt,
      boolean reorganized,
      boolean conflicting) {
    lastEventAt = TimestampPrecision.canonical(lastEventAt);
    validateObservation(facts, confirmations, lastEventAt);
    return new OnChainTransfer(facts, confirmations, lastEventAt, reorganized, conflicting);
  }

  public OnChainTransfer updateConfirmations(
      TransferFacts observedFacts, int observedConfirmations, Instant eventAt) {
    eventAt = TimestampPrecision.canonical(eventAt);
    validateObservation(observedFacts, observedConfirmations, eventAt);
    requireSameIdentity(observedFacts);
    if (!facts.matches(observedFacts)) {
      return withConflict();
    }
    if (reorganized || eventAt.isBefore(lastEventAt)) {
      return this;
    }
    if (eventAt.equals(lastEventAt)) {
      return observedConfirmations > confirmations
          ? new OnChainTransfer(facts, observedConfirmations, eventAt, false, conflicting)
          : this;
    }
    if (observedConfirmations < confirmations) {
      return withConflict();
    }
    return new OnChainTransfer(facts, observedConfirmations, eventAt, false, conflicting);
  }

  public OnChainTransfer reorganize(TransferFacts observedFacts, Instant eventAt) {
    eventAt = TimestampPrecision.canonical(eventAt);
    validateObservation(observedFacts, 0, eventAt);
    requireSameIdentity(observedFacts);
    if (!facts.matches(observedFacts)) {
      return withConflict();
    }
    if (reorganized) {
      return this;
    }
    Instant latest = eventAt.isAfter(lastEventAt) ? eventAt : lastEventAt;
    return new OnChainTransfer(facts, confirmations, latest, true, conflicting);
  }

  public boolean isConfirmedBy(ConfirmationPolicy policy) {
    return !reorganized
        && !conflicting
        && facts.identity().networkCode().equals(policy.networkCode())
        && policy.isSatisfiedBy(confirmations);
  }

  public TransferFacts facts() {
    return facts;
  }

  public int confirmations() {
    return confirmations;
  }

  public Instant lastEventAt() {
    return lastEventAt;
  }

  public boolean isReorganized() {
    return reorganized;
  }

  public boolean hasConflictingFacts() {
    return conflicting;
  }

  private OnChainTransfer withConflict() {
    return conflicting
        ? this
        : new OnChainTransfer(facts, confirmations, lastEventAt, reorganized, true);
  }

  private void requireSameIdentity(TransferFacts observedFacts) {
    if (!facts.identity().equals(observedFacts.identity())) {
      throw new DomainRuleViolation("Observation belongs to another transfer identity");
    }
  }

  private static void validateObservation(TransferFacts facts, int confirmations, Instant eventAt) {
    Objects.requireNonNull(facts);
    Objects.requireNonNull(eventAt);
    if (confirmations < 0 || eventAt.isBefore(facts.occurredAt())) {
      throw new DomainRuleViolation("Observation confirmations or emission time is invalid");
    }
  }
}
