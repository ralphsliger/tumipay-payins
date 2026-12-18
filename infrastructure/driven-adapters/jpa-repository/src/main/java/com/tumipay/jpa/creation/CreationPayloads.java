package com.tumipay.jpa.creation;

import com.tumipay.jpa.payin.NotificationPayloads;
import com.tumipay.model.payin.PayInSnapshot;
import java.util.UUID;

public interface CreationPayloads extends NotificationPayloads {

  StoredCreationReply allocated(PayInSnapshot payIn);

  StoredCreationReply permanentFailure(UUID payInId);
}
