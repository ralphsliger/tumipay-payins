package com.tumipay.model.payin.gateways;

import com.tumipay.model.payin.PayIn;
import com.tumipay.model.transfer.ChainAddress;
import java.util.Optional;
import java.util.UUID;

public interface PayInQuery {

  /** Bounded aggregate only; no complete transfer/history collection. */
  Optional<PayIn> findById(UUID payInId);

  /** Routing hint only; ownership must be revalidated inside the guarded write transaction. */
  Optional<UUID> findIdByDepositAddress(ChainAddress address);
}
