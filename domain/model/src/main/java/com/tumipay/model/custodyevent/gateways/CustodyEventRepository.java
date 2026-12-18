package com.tumipay.model.custodyevent.gateways;

import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.custodyevent.ReceivedCustodyEvent;

public interface CustodyEventRepository {

  CustodyReceipt accept(ReceivedCustodyEvent event);
}
