package com.tumipay.persistence.payload;

import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.PayInTransition;
import java.util.UUID;

public interface NotificationPayloads {

  byte[] notification(UUID notificationId, PayInSnapshot payIn, PayInTransition transition);
}
