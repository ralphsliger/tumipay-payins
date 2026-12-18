package com.tumipay.model.payin;

import com.tumipay.model.exception.DomainRuleViolation;
import java.io.Serial;

public final class InvalidPayInTransition extends DomainRuleViolation {

  @Serial private static final long serialVersionUID = 1L;

  public InvalidPayInTransition(PayInState from, PayInState to) {
    super("Pay-in transition is not permitted: " + from + " -> " + to);
  }
}
