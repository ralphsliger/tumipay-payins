package com.tumipay.api.payin;

import java.io.Serial;

final class PayInRequestProblem extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
  private final int status;

  PayInRequestProblem(int status) {
    super("Invalid representation");
    this.status = status;
  }

  int status() {
    return status;
  }
}
