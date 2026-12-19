package com.tumipay.model.notificationdelivery.gateways;

import com.tumipay.model.notificationdelivery.DeliveryResult;
import com.tumipay.model.notificationdelivery.NotificationDelivery;

public interface MerchantWebhookSender {

  DeliveryResult send(NotificationDelivery delivery);
}
