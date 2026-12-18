package com.tumipay.model.payin;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.time.TimestampPrecision;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public record PayInSnapshot(
    UUID id,
    PayInTerms terms,
    PayInState state,
    Set<HoldReason> holdReasons,
    Optional<DepositAddress> depositAddress,
    Optional<TransferIdentity> candidate,
    Optional<SettlementReference> settlement,
    long sequence,
    Instant changedAt) {

  public PayInSnapshot {
    Objects.requireNonNull(id);
    Objects.requireNonNull(terms);
    Objects.requireNonNull(state);
    Set<HoldReason> reasons = EnumSet.noneOf(HoldReason.class);
    reasons.addAll(holdReasons);
    holdReasons = Collections.unmodifiableSet(reasons);
    Objects.requireNonNull(depositAddress);
    Objects.requireNonNull(candidate);
    Objects.requireNonNull(settlement);
    changedAt = TimestampPrecision.canonical(changedAt);
    if (sequence < 1
        || changedAt.isBefore(terms.createdAt())
        || ((state == PayInState.ON_HOLD) != !holdReasons.isEmpty())) {
      throw new DomainRuleViolation("Pay-in snapshot state, reasons or history is inconsistent");
    }
    if (depositAddress.isPresent()
        && (!depositAddress.get().payInId().equals(id)
            || !depositAddress
                .get()
                .address()
                .networkCode()
                .equals(terms.asset().deployment().networkCode()))) {
      throw new DomainRuleViolation("Deposit address does not belong to the payment");
    }
    if (candidate.isPresent()
        && (!candidate.get().networkCode().equals(terms.asset().deployment().networkCode())
            || depositAddress.isEmpty())) {
      throw new DomainRuleViolation("Candidate requires the assigned payment network/address");
    }
    if ((state == PayInState.AWAITING_PAYMENT
            || state == PayInState.DETECTED
            || state == PayInState.CONFIRMED
            || state == PayInState.SETTLED)
        && depositAddress.isEmpty()) {
      throw new DomainRuleViolation("Payment state requires an assigned deposit address");
    }
    if ((state == PayInState.DETECTED
            || state == PayInState.CONFIRMED
            || state == PayInState.SETTLED)
        && candidate.isEmpty()) {
      throw new DomainRuleViolation("Observed payment state requires a candidate");
    }
    if ((state == PayInState.CREATED
            || state == PayInState.AWAITING_PAYMENT
            || state == PayInState.EXPIRED)
        && candidate.isPresent()) {
      throw new DomainRuleViolation("Unpaid state cannot retain an active candidate");
    }
    if (state == PayInState.CREATED
        && (sequence != 1
            || depositAddress.isPresent()
            || settlement.isPresent()
            || !changedAt.equals(terms.createdAt()))) {
      throw new DomainRuleViolation("Created snapshot cannot contain later effects");
    }
    if (state == PayInState.SETTLED && settlement.isEmpty()) {
      throw new DomainRuleViolation("Settled snapshot requires its accounting reference");
    }
    if (settlement.isPresent()) {
      SettlementReference reference = settlement.get();
      if ((state != PayInState.SETTLED && state != PayInState.ON_HOLD)
          || !candidate.equals(Optional.of(reference.transfer()))
          || depositAddress.isEmpty()
          || (reference.reversalEntryId().isPresent()
              && (state != PayInState.ON_HOLD || !holdReasons.contains(HoldReason.REORGANIZED)))) {
        throw new DomainRuleViolation("Accounting reference and lifecycle state are inconsistent");
      }
    }
  }
}
