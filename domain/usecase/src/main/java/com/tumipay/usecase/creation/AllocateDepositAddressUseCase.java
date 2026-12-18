package com.tumipay.usecase.creation;

import com.tumipay.model.creation.AllocationClaim;
import com.tumipay.model.creation.AllocationLease;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.model.creation.gateways.CreationStore;
import com.tumipay.model.payin.AddressAllocation;
import com.tumipay.model.payin.gateways.CustodyProvider;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

public final class AllocateDepositAddressUseCase {

  private final CreationStore store;
  private final CustodyProvider provider;
  private final Clock clock;

  public AllocateDepositAddressUseCase(CreationStore store, CustodyProvider provider, Clock clock) {
    this.store = store;
    this.provider = provider;
    this.clock = clock;
  }

  public CreationOutcome execute(UUID payInId) {
    return switch (store.claim(payInId)) {
      case AllocationClaim.Acquired acquired -> allocate(acquired.lease());
      case AllocationClaim.Busy busy ->
          new CreationOutcome(payInId, CreationOutcome.Status.BUSY, busy.retryAfterSeconds());
      case AllocationClaim.Deferred deferred ->
          new CreationOutcome(
              payInId,
              deferred.exhausted()
                  ? CreationOutcome.Status.RETRY_EXHAUSTED
                  : CreationOutcome.Status.RETRYABLE,
              deferred.retryAfterSeconds());
      case AllocationClaim.Completed completed -> CreationOutcome.completed(completed.creation());
    };
  }

  private CreationOutcome allocate(AllocationLease lease) {
    AddressAllocation result =
        provider.allocateDepositAddress(lease.payInId(), lease.merchantId(), lease.deployment());
    return switch (result) {
      case AddressAllocation.Allocated allocated ->
          store.completeAllocation(
              lease,
              Optional.of(allocated.address()),
              payIn -> payIn.attachAddress(allocated.address(), clock.instant()));
      case AddressAllocation.PermanentFailure ignored ->
          store.completeAllocation(
              lease, Optional.empty(), payIn -> payIn.failPermanently(clock.instant()));
      case AddressAllocation.RetryableFailure ignored -> store.retryAllocation(lease);
    };
  }
}
