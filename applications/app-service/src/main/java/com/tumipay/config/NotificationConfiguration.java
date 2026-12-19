package com.tumipay.config;

import com.tumipay.model.notificationdelivery.RetryPolicy;
import com.tumipay.notification.adapter.ExactHttpsWebhookDestinations;
import com.tumipay.notification.adapter.RestClientMerchantWebhookSender;
import com.tumipay.notification.security.PublicAddressResolver;
import com.tumipay.persistence.adapter.JpaNotificationDeliveries;
import com.tumipay.persistence.adapter.JpaOperationalBacklog;
import com.tumipay.scheduler.NotificationDispatchJob;
import com.tumipay.usecase.dispatchnotifications.DispatchNotificationsUseCase;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
public class NotificationConfiguration {

  private static final Logger LOGGER = LoggerFactory.getLogger(NotificationConfiguration.class);

  @Bean
  public DispatchNotificationsUseCase dispatchNotificationsUseCase(
      EntityManager payInEntityManager,
      PlatformTransactionManager transactions,
      Clock clock,
      NotificationProperties notifications,
      PayInProperties payIns) {
    Set<String> simulationHosts =
        notifications.simulationReceiver().map(URI::getHost).map(Set::of).orElse(Set.of());
    if (!simulationHosts.isEmpty()) {
      LOGGER.warn("Notification egress runs in SIMULATION mode towards one fixed receiver");
    }
    PublicAddressResolver resolver =
        new PublicAddressResolver(InetAddress::getAllByName, simulationHosts);
    RestClientMerchantWebhookSender sender =
        RestClientMerchantWebhookSender.safe(
            resolver,
            notifications.connectTimeout(),
            notifications.readTimeout(),
            new ExactHttpsWebhookDestinations(payIns.webhookAllowedHosts()),
            notifications.signingKeyBytes(),
            notifications.simulationReceiver());
    return new DispatchNotificationsUseCase(
        new JpaNotificationDeliveries(payInEntityManager, transactions),
        sender,
        new RetryPolicy(
            notifications.attempts(), notifications.backoffBase(), notifications.backoffCap()),
        clock,
        bound -> ThreadLocalRandom.current().nextLong(bound),
        notifications.batchSize(),
        notifications.lease());
  }

  @Bean
  NotificationDispatchJob notificationDispatchJob(
      DispatchNotificationsUseCase dispatchNotificationsUseCase) {
    return new NotificationDispatchJob(dispatchNotificationsUseCase);
  }

  @Bean
  JpaOperationalBacklog operationalBacklog(
      EntityManager payInEntityManager, Clock clock, MeterRegistry registry) {
    JpaOperationalBacklog backlog = new JpaOperationalBacklog(payInEntityManager, clock);
    for (String status : JpaOperationalBacklog.NOTIFICATION_STATUSES) {
      Gauge.builder("tumipay.notifications", backlog, work -> work.notifications(status))
          .tag("status", status.toLowerCase())
          .register(registry);
    }
    for (String status : JpaOperationalBacklog.CUSTODY_EVENT_STATUSES) {
      Gauge.builder("tumipay.custody.events", backlog, work -> work.custodyEvents(status))
          .tag("status", status.toLowerCase())
          .register(registry);
    }
    Gauge.builder(
            "tumipay.notifications.oldest.pending.age",
            backlog,
            JpaOperationalBacklog::oldestPendingNotificationSeconds)
        .baseUnit("seconds")
        .register(registry);
    return backlog;
  }
}
