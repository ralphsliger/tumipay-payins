package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.fixture.PayInFixture;
import org.junit.jupiter.api.Test;

class AddressAllocationTest {

  @Test
  void allocatedOutcomeRequiresAndPreservesItsDepositAddress() {
    AddressAllocation.Allocated success = new AddressAllocation.Allocated(PayInFixture.address());
    assertThat(success.address()).isEqualTo(PayInFixture.address());
    assertThatThrownBy(() -> new AddressAllocation.Allocated(null))
        .isInstanceOf(NullPointerException.class);
  }
}
