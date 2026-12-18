package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.fixture.PayInFixture;
import org.junit.jupiter.api.Test;

class AddressAllocationTest {

  @Test
  void allocationHasExplicitSuccessRetryableAndPermanentOutcomes() {
    AddressAllocation success = new AddressAllocation.Allocated(PayInFixture.address());
    assertThat(success).isInstanceOf(AddressAllocation.Allocated.class);
    assertThat(((AddressAllocation.Allocated) success).address()).isEqualTo(PayInFixture.address());
    assertThat(new AddressAllocation.RetryableFailure())
        .isNotEqualTo(new AddressAllocation.PermanentFailure());
    assertThatThrownBy(() -> new AddressAllocation.Allocated(null))
        .isInstanceOf(NullPointerException.class);
  }
}
