package com.tumipay.model.transfer.gateways;

import com.tumipay.model.transfer.CanonicalTransfer;
import com.tumipay.model.transfer.TransferIdentity;
import java.util.Optional;

public interface CanonicalTransferQuery {

  Optional<CanonicalTransfer> findByIdentity(TransferIdentity identity);
}
