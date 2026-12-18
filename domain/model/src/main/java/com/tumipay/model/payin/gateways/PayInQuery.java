package com.tumipay.model.payin.gateways;

import com.tumipay.model.payin.PayIn;
import com.tumipay.model.transfer.ChainAddress;
import java.util.Optional;
import java.util.UUID;

public interface PayInQuery {

  Optional<PayIn> findById(UUID payInId);

  Optional<UUID> findIdByDepositAddress(ChainAddress address);
}
