package com.tumipay.model.payin;

public enum PayInState {
  CREATED,
  AWAITING_PAYMENT,
  DETECTED,
  CONFIRMED,
  SETTLED,
  EXPIRED,
  ON_HOLD,
  FAILED;

  public boolean requiresDepositAddress() {
    return this == AWAITING_PAYMENT || requiresCandidate();
  }

  public boolean requiresCandidate() {
    return this == DETECTED || this == CONFIRMED || this == SETTLED;
  }

  public boolean permitsCandidate() {
    return this != CREATED && this != AWAITING_PAYMENT && this != EXPIRED;
  }

  public boolean canTransitionTo(PayInState next) {
    return switch (this) {
      case CREATED -> next == AWAITING_PAYMENT || next == EXPIRED || next == FAILED;
      case AWAITING_PAYMENT ->
          next == DETECTED
              || next == CONFIRMED
              || next == EXPIRED
              || next == ON_HOLD
              || next == FAILED;
      case DETECTED ->
          next == CONFIRMED || next == AWAITING_PAYMENT || next == ON_HOLD || next == FAILED;
      case CONFIRMED ->
          next == SETTLED || next == AWAITING_PAYMENT || next == ON_HOLD || next == FAILED;
      case SETTLED -> next == ON_HOLD;
      case EXPIRED ->
          next == DETECTED
              || next == CONFIRMED
              || next == AWAITING_PAYMENT
              || next == ON_HOLD
              || next == FAILED;
      case ON_HOLD -> next == AWAITING_PAYMENT;
      case FAILED -> next == ON_HOLD;
    };
  }
}
