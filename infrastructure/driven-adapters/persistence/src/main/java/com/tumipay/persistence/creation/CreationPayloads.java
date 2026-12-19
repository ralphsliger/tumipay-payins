package com.tumipay.persistence.creation;

import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.persistence.payin.NotificationPayloads;
import java.util.UUID;

public interface CreationPayloads extends NotificationPayloads {

  StoredCreationReply allocated(PayInSnapshot payIn);

  StoredCreationReply permanentFailure(UUID payInId);
}
