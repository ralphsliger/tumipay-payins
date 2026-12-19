package com.tumipay.usecase.allocatedepositaddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tumipay.model.creation.AllocationClaim;
import com.tumipay.model.creation.AllocationLease;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.model.creation.gateways.CreationStore;
import com.tumipay.model.payin.AddressAllocation;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.gateways.CustodyProvider;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.usecase.fixture.CreationFixture;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AllocateDepositAddressUseCaseTest {

  @Mock private CreationStore store;
  @Mock private CustodyProvider provider;
  @Captor private ArgumentCaptor<Function<PayIn, PayInChange>> decisions;

  @Test
  void successfulAllocationAppliesDomainBehaviorInsideTheGuardedCompletion() {
    AllocationLease lease = lease();
    DepositAddress address =
        new DepositAddress(
            lease.payInId(),
            "SIMULATED_CUSTODY",
            ChainAddress.evm("ETHEREUM", "0x" + "2".repeat(40)));
    CreationOutcome allocated =
        new CreationOutcome(lease.payInId(), CreationOutcome.Status.ALLOCATED, 0);
    when(store.claim(lease.payInId())).thenReturn(new AllocationClaim.Acquired(lease));
    when(provider.allocateDepositAddress(lease.payInId(), lease.merchantId(), lease.deployment()))
        .thenReturn(new AddressAllocation.Allocated(address));
    when(store.completeAllocation(eq(lease), eq(Optional.of(address)), decisions.capture()))
        .thenReturn(allocated);

    assertThat(useCase().execute(lease.payInId())).isEqualTo(allocated);
    PayInChange change = decisions.getValue().apply(CreationFixture.created());
    assertThat(change.payIn().state()).isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(change.payIn().snapshot().depositAddress()).contains(address);
    assertThat(change.journal()).isEmpty();
  }

  @Test
  void exhaustedWorkDoesNotCallCustodyOrBecomePermanentFailure() {
    when(store.claim(CreationFixture.PAY_IN_ID))
        .thenReturn(new AllocationClaim.Deferred(300, true));

    assertThat(useCase().execute(CreationFixture.PAY_IN_ID).status())
        .isEqualTo(CreationOutcome.Status.RETRY_EXHAUSTED);
    verifyNoInteractions(provider);
  }

  @Test
  void activeLeaseReturnsBusyWithoutCallingCustody() {
    when(store.claim(CreationFixture.PAY_IN_ID)).thenReturn(new AllocationClaim.Busy(30));

    assertThat(useCase().execute(CreationFixture.PAY_IN_ID))
        .isEqualTo(new CreationOutcome(CreationFixture.PAY_IN_ID, CreationOutcome.Status.BUSY, 30));
    verifyNoInteractions(provider);
  }

  private AllocateDepositAddressUseCase useCase() {
    return new AllocateDepositAddressUseCase(
        store, provider, Clock.fixed(CreationFixture.CREATED_AT.plusSeconds(1), ZoneOffset.UTC));
  }

  private static AllocationLease lease() {
    return new AllocationLease(
        CreationFixture.PAY_IN_ID,
        CreationFixture.MERCHANT_ID,
        CreationFixture.asset().deployment(),
        1,
        1);
  }
}
