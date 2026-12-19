package com.tumipay.scheduler;

import com.tumipay.model.notificationdelivery.StoppedNotification;
import com.tumipay.usecase.dispatchnotifications.DispatchNotificationsUseCase;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

@RequiredArgsConstructor
public final class NotificationDispatchJob {

  private static final Logger LOGGER = LoggerFactory.getLogger(NotificationDispatchJob.class);

  private final DispatchNotificationsUseCase dispatchNotificationsUseCase;

  @Scheduled(
      initialDelayString = "${tumipay.notifications.dispatch-interval}",
      fixedDelayString = "${tumipay.notifications.dispatch-interval}")
  void run() {
    for (StoppedNotification stopped : dispatchNotificationsUseCase.dispatchDue().stopped()) {
      LOGGER.warn(
          "Notification {} for pay-in {} stopped as {} and needs operator redrive",
          stopped.notificationId(),
          stopped.payInId(),
          stopped.status());
    }
  }
}
