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
    if (sequence < 1 || changedAt.isBefore(terms.createdAt())) {
      throw new DomainRuleViolation("Pay-in history must be positive and cannot predate creation");
    }
    if ((state == PayInState.ON_HOLD) != !holdReasons.isEmpty()) {
      throw new DomainRuleViolation("Only held pay-ins require hold reasons");
    }
    validateAddress(id, terms, state, depositAddress);
    validateCandidate(terms, state, depositAddress, candidate);
    if (state == PayInState.CREATED
        && (sequence != 1
            || depositAddress.isPresent()
            || settlement.isPresent()
            || !changedAt.equals(terms.createdAt()))) {
      throw new DomainRuleViolation("Created snapshot cannot contain later effects");
    }
    validateSettlement(state, holdReasons, depositAddress, candidate, settlement);
  }

  private static void validateAddress(
      UUID id, PayInTerms terms, PayInState state, Optional<DepositAddress> depositAddress) {
    if (depositAddress.isPresent()
        && (!depositAddress.get().payInId().equals(id)
            || !depositAddress
                .get()
                .address()
                .networkCode()
                .equals(terms.asset().deployment().networkCode()))) {
      throw new DomainRuleViolation("Deposit address does not belong to the payment");
    }
    if (state.requiresDepositAddress() && depositAddress.isEmpty()) {
      throw new DomainRuleViolation("Payment state requires an assigned deposit address");
    }
  }

  private static void validateCandidate(
      PayInTerms terms,
      PayInState state,
      Optional<DepositAddress> depositAddress,
      Optional<TransferIdentity> candidate) {
    if (candidate.isPresent()
        && (!candidate.get().networkCode().equals(terms.asset().deployment().networkCode())
            || depositAddress.isEmpty())) {
      throw new DomainRuleViolation("Candidate requires the assigned payment network/address");
    }
    if (state.requiresCandidate() && candidate.isEmpty()) {
      throw new DomainRuleViolation("Observed payment state requires a candidate");
    }
    if (!state.permitsCandidate() && candidate.isPresent()) {
      throw new DomainRuleViolation("Unpaid state cannot retain an active candidate");
    }
  }

  private static void validateSettlement(
      PayInState state,
      Set<HoldReason> holdReasons,
      Optional<DepositAddress> depositAddress,
      Optional<TransferIdentity> candidate,
      Optional<SettlementReference> settlement) {
    if (settlement.isEmpty()) {
      if (state == PayInState.SETTLED) {
        throw new DomainRuleViolation("Settled snapshot requires its accounting reference");
      }
      return;
    }
    SettlementReference reference = settlement.get();
    if (state != PayInState.SETTLED && state != PayInState.ON_HOLD) {
      throw new DomainRuleViolation("Only settled or held payments can retain accounting");
    }
    if (!candidate.equals(Optional.of(reference.transfer())) || depositAddress.isEmpty()) {
      throw new DomainRuleViolation("Accounting reference requires its candidate and address");
    }
    if (reference.reversalEntryId().isPresent()
        && (state != PayInState.ON_HOLD || !holdReasons.contains(HoldReason.REORGANIZED))) {
      throw new DomainRuleViolation("Reversed payment must remain held for reorganization");
    }
  }
}
