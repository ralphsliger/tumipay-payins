package com.tumipay.model.notificationdelivery.gateways;

import com.tumipay.model.notificationdelivery.DeliveryCompletion;
import com.tumipay.model.notificationdelivery.NotificationDelivery;
import com.tumipay.model.notificationdelivery.StoppedNotification;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NotificationDeliveryRepository {

  List<StoppedNotification> exhaustAbandoned(int maximumAttempts, Instant now, int limit);

  Optional<NotificationDelivery> claimNext(Instant now, Duration lease, int maximumAttempts);

  boolean complete(DeliveryCompletion completion);
}
