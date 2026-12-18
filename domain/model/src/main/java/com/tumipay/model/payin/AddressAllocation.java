package com.tumipay.model.payin;

import java.util.Objects;

public sealed interface AddressAllocation {

  record Allocated(DepositAddress address) implements AddressAllocation {
    public Allocated {
      Objects.requireNonNull(address);
    }
  }

  record RetryableFailure() implements AddressAllocation {}

  record PermanentFailure() implements AddressAllocation {}
}
