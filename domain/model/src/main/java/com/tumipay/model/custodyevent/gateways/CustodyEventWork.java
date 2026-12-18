package com.tumipay.model.custodyevent.gateways;

import com.tumipay.model.custodyevent.EventFold;
import com.tumipay.model.custodyevent.EventLease;
import com.tumipay.model.custodyevent.FoldOutcome;
import java.util.List;
import java.util.function.Function;

public interface CustodyEventWork {

  int exhaustAbandoned();

  List<EventLease> claimDue(int limit);

  void fold(EventLease lease, Function<EventFold, FoldOutcome> decision);

  void reschedule(EventLease lease, String failure);
}
