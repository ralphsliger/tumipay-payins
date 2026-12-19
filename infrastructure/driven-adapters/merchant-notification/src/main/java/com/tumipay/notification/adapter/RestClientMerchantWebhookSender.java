package com.tumipay.notification.adapter;

import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.merchant.gateways.WebhookDestinations;
import com.tumipay.model.notificationdelivery.DeliveryResult;
import com.tumipay.model.notificationdelivery.FailureCategory;
import com.tumipay.model.notificationdelivery.NotificationDelivery;
import com.tumipay.model.notificationdelivery.gateways.MerchantWebhookSender;
import com.tumipay.notification.config.SafeWebhookClients;
import com.tumipay.notification.exception.NonPublicDestination;
import com.tumipay.notification.security.PublicAddressResolver;
import com.tumipay.notification.security.WebhookSignature;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

public final class RestClientMerchantWebhookSender implements MerchantWebhookSender {

  private final RestClient client;
  private final WebhookDestinations destinations;
  private final Map<String, byte[]> signingKeys;
  private final Optional<URI> simulationReceiver;

  public RestClientMerchantWebhookSender(
      RestClient client,
      WebhookDestinations destinations,
      Map<String, byte[]> signingKeys,
      Optional<URI> simulationReceiver) {
    for (byte[] key : signingKeys.values()) {
      if (key.length < WebhookSignature.MINIMUM_KEY_BYTES) {
        throw new IllegalArgumentException("Signing keys must have at least 32 bytes");
      }
    }
    this.client = client;
    this.destinations = destinations;
    this.signingKeys = Map.copyOf(signingKeys);
    this.simulationReceiver = simulationReceiver;
  }

  public static RestClientMerchantWebhookSender safe(
      PublicAddressResolver resolver,
      Duration connectTimeout,
      Duration readTimeout,
      WebhookDestinations destinations,
      Map<String, byte[]> signingKeys,
      Optional<URI> simulationReceiver) {
    return new RestClientMerchantWebhookSender(
        SafeWebhookClients.create(resolver, connectTimeout, readTimeout),
        destinations,
        signingKeys,
        simulationReceiver);
  }

  @Override
  public DeliveryResult send(NotificationDelivery delivery) {
    if (!isAllowed(delivery.destination())) {
      return DeliveryResult.rejected(FailureCategory.DESTINATION_REJECTED);
    }
    byte[] key = signingKeys.get(delivery.signingKeyReference());
    if (key == null) {
      return DeliveryResult.rejected(FailureCategory.SIGNING_KEY_UNAVAILABLE);
    }
    byte[] payload = delivery.payload();
    try {
      return client
          .post()
          .uri(simulationReceiver.orElse(delivery.destination()))
          .contentType(MediaType.APPLICATION_JSON)
          .header("X-Notification-Id", delivery.notificationId().toString())
          .header("X-TumiPay-Signature", WebhookSignature.sign(key, payload))
          .body(payload)
          .exchange(
              (request, response) -> DeliveryResult.ofStatus(response.getStatusCode().value()));
    } catch (RestClientException exception) {
      return isNonPublic(exception)
          ? DeliveryResult.rejected(FailureCategory.DESTINATION_REJECTED)
          : DeliveryResult.transportFailure();
    }
  }

  private boolean isAllowed(URI destination) {
    try {
      destinations.requireAllowed(destination);
      return true;
    } catch (ApplicationProblem rejected) {
      return false;
    }
  }

  private static boolean isNonPublic(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof NonPublicDestination) {
        return true;
      }
    }
    return false;
  }
}
