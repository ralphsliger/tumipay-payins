package com.tumipay.usecase.dispatchnotifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tumipay.model.notificationdelivery.DeliveryCompletion;
import com.tumipay.model.notificationdelivery.DeliveryResult;
import com.tumipay.model.notificationdelivery.DeliveryStatus;
import com.tumipay.model.notificationdelivery.NotificationDelivery;
import com.tumipay.model.notificationdelivery.RetryPolicy;
import com.tumipay.model.notificationdelivery.StoppedNotification;
import com.tumipay.model.notificationdelivery.gateways.MerchantWebhookSender;
import com.tumipay.model.notificationdelivery.gateways.NotificationDeliveryRepository;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DispatchNotificationsUseCaseTest {

  private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
  private static final Duration LEASE = Duration.ofSeconds(30);
  private static final UUID PAY_IN = UUID.fromString("22222222-2222-4222-8222-222222222222");

  @Mock private NotificationDeliveryRepository deliveries;
  @Mock private MerchantWebhookSender sender;
  @Captor private ArgumentCaptor<DeliveryCompletion> completion;
  private DispatchNotificationsUseCase useCase;

  @BeforeEach
  void setup() {
    useCase =
        new DispatchNotificationsUseCase(
            deliveries,
            sender,
            new RetryPolicy(3, Duration.ofSeconds(1), Duration.ofSeconds(300)),
            Clock.fixed(NOW, ZoneOffset.UTC),
            bound -> bound / 2,
            2,
            LEASE);
  }

  @Test
  void deliversClaimedNotificationsUntilNoneAreDue() {
    NotificationDelivery first = delivery(1, 1);
    when(deliveries.exhaustAbandoned(3, NOW, 2)).thenReturn(List.of());
    when(deliveries.claimNext(NOW, LEASE, 3)).thenReturn(Optional.of(first), Optional.empty());
    when(sender.send(first)).thenReturn(DeliveryResult.ofStatus(200));
    when(deliveries.complete(completion.capture())).thenReturn(true);

    DispatchNotificationsUseCase.DispatchReport report = useCase.dispatchDue();

    assertThat(report.sent()).isEqualTo(1);
    assertThat(report.stopped()).isEmpty();
    assertThat(completion.getValue().status()).isEqualTo(DeliveryStatus.DELIVERED);
    assertThat(completion.getValue().finishedAt()).isEqualTo(NOW);
  }

  @Test
  void sendsNoMoreThanTheBatchSizeAndBacksOffRetryableFailures() {
    NotificationDelivery first = delivery(1, 1);
    NotificationDelivery second = delivery(2, 1);
    when(deliveries.exhaustAbandoned(3, NOW, 2)).thenReturn(List.of());
    when(deliveries.claimNext(NOW, LEASE, 3)).thenReturn(Optional.of(first), Optional.of(second));
    when(sender.send(first)).thenReturn(DeliveryResult.ofStatus(503));
    when(sender.send(second)).thenReturn(DeliveryResult.transportFailure());
    when(deliveries.complete(completion.capture())).thenReturn(true);

    DispatchNotificationsUseCase.DispatchReport report = useCase.dispatchDue();

    assertThat(report.sent()).isEqualTo(2);
    assertThat(completion.getAllValues())
        .extracting(DeliveryCompletion::nextAttemptAt)
        .containsExactly(Optional.of(NOW.plusMillis(500)), Optional.of(NOW.plusMillis(500)));
  }

  @Test
  void reportsPermanentFailureAndExhaustionForOperators() {
    NotificationDelivery rejected = delivery(1, 1);
    NotificationDelivery last = delivery(2, 3);
    StoppedNotification abandoned =
        new StoppedNotification(new UUID(9, 9), PAY_IN, DeliveryStatus.EXHAUSTED);
    when(deliveries.exhaustAbandoned(3, NOW, 2)).thenReturn(List.of(abandoned));
    when(deliveries.claimNext(NOW, LEASE, 3)).thenReturn(Optional.of(rejected), Optional.of(last));
    when(sender.send(rejected)).thenReturn(DeliveryResult.ofStatus(410));
    when(sender.send(last)).thenReturn(DeliveryResult.ofStatus(500));
    when(deliveries.complete(completion.capture())).thenReturn(true);

    DispatchNotificationsUseCase.DispatchReport report = useCase.dispatchDue();

    assertThat(report.stopped())
        .containsExactly(
            abandoned,
            new StoppedNotification(rejected.notificationId(), PAY_IN, DeliveryStatus.FAILED),
            new StoppedNotification(last.notificationId(), PAY_IN, DeliveryStatus.EXHAUSTED));
  }

  @Test
  void lostLeaseRecordsNothingAndReportsNothing() {
    NotificationDelivery stale = delivery(1, 3);
    when(deliveries.exhaustAbandoned(3, NOW, 2)).thenReturn(List.of());
    when(deliveries.claimNext(NOW, LEASE, 3)).thenReturn(Optional.of(stale), Optional.empty());
    when(sender.send(stale)).thenReturn(DeliveryResult.ofStatus(400));
    when(deliveries.complete(completion.capture())).thenReturn(false);

    DispatchNotificationsUseCase.DispatchReport report = useCase.dispatchDue();

    assertThat(report.stopped()).isEmpty();
    assertThat(report.sent()).isEqualTo(1);
  }

  @Test
  void nothingDueSendsNothing() {
    when(deliveries.exhaustAbandoned(3, NOW, 2)).thenReturn(List.of());
    when(deliveries.claimNext(NOW, LEASE, 3)).thenReturn(Optional.empty());

    assertThat(useCase.dispatchDue().sent()).isZero();
    verify(sender, never()).send(delivery(1, 1));
  }

  private static NotificationDelivery delivery(long sequence, int attempt) {
    return new NotificationDelivery(
        new UUID(5, sequence),
        PAY_IN,
        sequence,
        URI.create("https://merchant.example.com/tumipay/events"),
        "TUMIPAY_MERCHANT_DEMO_WEBHOOK_SECRET",
        ("{\"sequence\":" + sequence + "}").getBytes(StandardCharsets.UTF_8),
        attempt,
        attempt);
  }
}
