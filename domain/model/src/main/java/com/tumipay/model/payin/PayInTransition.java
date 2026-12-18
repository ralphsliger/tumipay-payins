package com.tumipay.model.payin;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.time.TimestampPrecision;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record PayInTransition(
    long sequence,
    Optional<PayInState> previous,
    PayInState state,
    Set<HoldReason> holdReasons,
    TransitionReason reason,
    Instant changedAt,
    FinancialEffect financialEffect) {

  public PayInTransition {
    Objects.requireNonNull(previous);
    Objects.requireNonNull(state);
    Set<HoldReason> reasons = EnumSet.noneOf(HoldReason.class);
    reasons.addAll(holdReasons);
    holdReasons = Collections.unmodifiableSet(reasons);
    Objects.requireNonNull(reason);
    changedAt = TimestampPrecision.canonical(changedAt);
    Objects.requireNonNull(financialEffect);
    if (sequence < 1 || ((state == PayInState.ON_HOLD) != !holdReasons.isEmpty())) {
      throw new DomainRuleViolation("Transition sequence or hold reasons are invalid");
    }
    validatePreviousState(sequence, previous, state, reason, financialEffect);
    if ((state == PayInState.SETTLED) != (financialEffect == FinancialEffect.SETTLEMENT)) {
      throw new DomainRuleViolation("Only settlement transitions can post settlement accounting");
    }
    if (financialEffect == FinancialEffect.REVERSAL && !canReverse(previous, state)) {
      throw new DomainRuleViolation("Reversal requires a settled or held payment entering hold");
    }
  }

  private static void validatePreviousState(
      long sequence,
      Optional<PayInState> previous,
      PayInState state,
      TransitionReason reason,
      FinancialEffect financialEffect) {
    if (previous.isEmpty()) {
      if (state != PayInState.CREATED
          || sequence != 1
          || reason != TransitionReason.CREATED
          || financialEffect != FinancialEffect.NONE) {
        throw new DomainRuleViolation("Only the initial created transition has no previous state");
      }
    } else if (!previous.get().canTransitionTo(state)
        && !(previous.get() == PayInState.ON_HOLD
            && state == PayInState.ON_HOLD
            && financialEffect == FinancialEffect.REVERSAL)) {
      throw new InvalidPayInTransition(previous.get(), state);
    }
  }

  private static boolean canReverse(Optional<PayInState> previous, PayInState state) {
    return state == PayInState.ON_HOLD
        && previous.isPresent()
        && (previous.get() == PayInState.SETTLED || previous.get() == PayInState.ON_HOLD);
  }
}
