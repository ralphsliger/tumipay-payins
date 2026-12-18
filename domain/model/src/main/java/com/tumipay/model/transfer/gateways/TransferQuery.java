package com.tumipay.model.transfer.gateways;

import com.tumipay.model.transfer.RecordedTransfer;
import com.tumipay.model.transfer.TransferIdentity;
import java.util.Optional;

public interface TransferQuery {

  Optional<RecordedTransfer> findByIdentity(TransferIdentity identity);
}
