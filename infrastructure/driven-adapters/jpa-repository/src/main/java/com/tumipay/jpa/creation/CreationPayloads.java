package com.tumipay.jpa.creation;

import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.PayInTransition;
import java.util.UUID;

public interface CreationPayloads {

  StoredCreationReply allocated(PayInSnapshot payIn);

  StoredCreationReply permanentFailure(UUID payInId);

  byte[] notification(UUID notificationId, PayInSnapshot payIn, PayInTransition transition);
}
