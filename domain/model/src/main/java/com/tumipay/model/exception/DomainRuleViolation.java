package com.tumipay.model.exception;

import java.io.Serial;

public class DomainRuleViolation extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public DomainRuleViolation(String message) {
    super(message);
  }
}
