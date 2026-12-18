package com.tumipay.model.creation;

public sealed interface AllocationClaim {

  record Acquired(AllocationLease lease) implements AllocationClaim {}

  record Busy(long retryAfterSeconds) implements AllocationClaim {}

  record Deferred(long retryAfterSeconds, boolean exhausted) implements AllocationClaim {}

  record Completed(CreationRecord creation) implements AllocationClaim {}
}
