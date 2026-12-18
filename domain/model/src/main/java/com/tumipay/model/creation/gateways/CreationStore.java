package com.tumipay.model.creation.gateways;

import com.tumipay.model.creation.AllocationClaim;
import com.tumipay.model.creation.AllocationLease;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.model.creation.CreationRecord;
import com.tumipay.model.creation.NewPayIn;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInChange;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

public interface CreationStore {

  Optional<CreationRecord> find(UUID merchantId, String idempotencyKey);

  CreationRecord reserve(NewPayIn order);

  AllocationClaim claim(UUID payInId);

  CreationOutcome completeAllocation(
      AllocationLease lease,
      Optional<DepositAddress> address,
      Function<PayIn, PayInChange> decision);

  CreationOutcome retryAllocation(AllocationLease lease);

  List<UUID> findDueAllocations(int limit);

  List<UUID> findExpiredUnpaid(int limit);

  void expireUnpaid(UUID payInId, Function<PayIn, PayInChange> decision);
}
