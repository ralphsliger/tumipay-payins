package com.tumipay.usecase.dispatchnotifications;

import com.tumipay.model.notificationdelivery.DeliveryCompletion;
import com.tumipay.model.notificationdelivery.DeliveryResult;
import com.tumipay.model.notificationdelivery.NotificationDelivery;
import com.tumipay.model.notificationdelivery.RetryPolicy;
import com.tumipay.model.notificationdelivery.StoppedNotification;
import com.tumipay.model.notificationdelivery.gateways.MerchantWebhookSender;
import com.tumipay.model.notificationdelivery.gateways.NotificationDeliveryRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.LongUnaryOperator;

public final class DispatchNotificationsUseCase {

  private final NotificationDeliveryRepository deliveries;
  private final MerchantWebhookSender sender;
  private final RetryPolicy retries;
  private final Clock clock;
  private final LongUnaryOperator randomBelow;
  private final int batchSize;
  private final Duration lease;

  public DispatchNotificationsUseCase(
      NotificationDeliveryRepository deliveries,
      MerchantWebhookSender sender,
      RetryPolicy retries,
      Clock clock,
      LongUnaryOperator randomBelow,
      int batchSize,
      Duration lease) {
    if (batchSize < 1 || batchSize > 100 || lease.isNegative() || lease.isZero()) {
      throw new IllegalArgumentException("Dispatch batch and lease must be positive and bounded");
    }
    this.deliveries = deliveries;
    this.sender = sender;
    this.retries = retries;
    this.clock = clock;
    this.randomBelow = randomBelow;
    this.batchSize = batchSize;
    this.lease = lease;
  }

  public DispatchReport dispatchDue() {
    List<StoppedNotification> stopped =
        new ArrayList<>(
            deliveries.exhaustAbandoned(retries.maximumAttempts(), clock.instant(), batchSize));
    int sent = 0;
    while (sent < batchSize) {
      Optional<NotificationDelivery> claimed =
          deliveries.claimNext(clock.instant(), lease, retries.maximumAttempts());
      if (claimed.isEmpty()) {
        break;
      }
      sent++;
      deliver(claimed.get()).ifPresent(stopped::add);
    }
    return new DispatchReport(sent, stopped);
  }

  private Optional<StoppedNotification> deliver(NotificationDelivery delivery) {
    DeliveryResult result = sender.send(delivery);
    DeliveryCompletion completion =
        retries.complete(delivery, result, clock.instant(), randomBelow);
    boolean recorded = deliveries.complete(completion);
    if (!recorded || !completion.status().stopsDelivery()) {
      return Optional.empty();
    }
    return Optional.of(
        new StoppedNotification(
            delivery.notificationId(), delivery.payInId(), completion.status()));
  }

  public record DispatchReport(int sent, List<StoppedNotification> stopped) {

    public DispatchReport {
      stopped = List.copyOf(stopped);
    }
  }
}
