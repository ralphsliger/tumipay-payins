package com.tumipay.notification.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tumipay.model.notificationdelivery.DeliveryOutcome;
import com.tumipay.model.notificationdelivery.DeliveryResult;
import com.tumipay.model.notificationdelivery.FailureCategory;
import com.tumipay.model.notificationdelivery.NotificationDelivery;
import com.tumipay.notification.config.SafeWebhookClients;
import com.tumipay.notification.security.PublicAddressResolver;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RestClientMerchantWebhookSenderTest {

  private static final String REFERENCE = "TUMIPAY_MERCHANT_DEMO_WEBHOOK_SECRET";
  private static final byte[] KEY =
      "synthetic-merchant-signing-key-0123456789".getBytes(StandardCharsets.UTF_8);
  private static final byte[] PAYLOAD =
      "{\"notification_id\":\"55555555-5555-4555-8555-555555555555\",\"sequence\":5}"
          .getBytes(StandardCharsets.UTF_8);

  private final AtomicInteger hits = new AtomicInteger();
  private final AtomicInteger redirectTargetHits = new AtomicInteger();
  private final AtomicReference<Received> received = new AtomicReference<>();
  private final List<String> acceptedEncodings = new CopyOnWriteArrayList<>();
  private final AtomicInteger status = new AtomicInteger(200);
  private final CountDownLatch release = new CountDownLatch(1);
  private HttpServer server;
  private URI receiver;

  @BeforeEach
  void startReceiver() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/hook", this::receive);
    server.createContext("/slow", this::slow);
    server.createContext("/encoded", this::unsupportedEncoding);
    server.createContext(
        "/moved", exchange -> respond(exchange, 302, "http://receiver.test:" + port() + "/target"));
    server.createContext(
        "/target",
        exchange -> {
          redirectTargetHits.incrementAndGet();
          respond(exchange, 200, null);
        });
    server.start();
    receiver = URI.create("http://receiver.test:" + port() + "/hook");
  }

  @AfterEach
  void stopReceiver() {
    release.countDown();
    server.stop(0);
  }

  @Test
  void signsTheExactStoredBytesWithStableIdentityHeaders() throws GeneralSecurityException {
    DeliveryResult result = simulationSender(receiver).send(delivery());

    Received request = received.get();
    assertThat(result.outcome()).isEqualTo(DeliveryOutcome.DELIVERED);
    assertThat(request.body()).isEqualTo(PAYLOAD);
    assertThat(request.notificationId()).isEqualTo("55555555-5555-4555-8555-555555555555");
    assertThat(request.contentType()).startsWith("application/json");
    assertThat(
            MessageDigest.isEqual(
                request.signature().getBytes(StandardCharsets.US_ASCII),
                expectedSignature(request.body()).getBytes(StandardCharsets.US_ASCII)))
        .isTrue();
  }

  @Test
  void classifiesMerchantStatusesWithoutFollowingRedirects() {
    status.set(503);
    DeliveryResult unavailable = simulationSender(receiver).send(delivery());
    status.set(400);
    DeliveryResult rejected = simulationSender(receiver).send(delivery());
    DeliveryResult redirected = simulationSender(path("/moved")).send(delivery());

    assertThat(unavailable.outcome()).isEqualTo(DeliveryOutcome.RETRY);
    assertThat(unavailable.statusCode()).hasValue(503);
    assertThat(rejected.outcome()).isEqualTo(DeliveryOutcome.FAILED);
    assertThat(redirected.failure()).contains(FailureCategory.REDIRECT);
    assertThat(redirectTargetHits).hasValue(0);
  }

  @Test
  void unsupportedResponseEncodingNeverExhaustsTheConnectionPool() {
    RestClientMerchantWebhookSender sender = simulationSender(path("/encoded"));
    List<DeliveryResult> results = new ArrayList<>();

    for (int delivery = 0; delivery < 6; delivery++) {
      results.add(sender.send(delivery()));
    }

    assertThat(results).containsOnly(DeliveryResult.ofStatus(200));
    assertThat(acceptedEncodings).containsOnlyNulls().hasSize(6);
  }

  @Test
  void slowMerchantIsAReadTimeoutRetry() {
    DeliveryResult result = simulationSender(path("/slow")).send(delivery());

    assertThat(result).isEqualTo(DeliveryResult.transportFailure());
  }

  @Test
  void refusedConnectionIsATransportRetry() throws IOException {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      closedPort = socket.getLocalPort();
    }

    DeliveryResult result =
        simulationSender(URI.create("http://receiver.test:" + closedPort + "/hook"))
            .send(delivery());

    assertThat(result).isEqualTo(DeliveryResult.transportFailure());
  }

  @Test
  void destinationOutsideTheAllowlistOrWithoutAKeyIsNeverRequested() {
    NotificationDelivery foreign =
        delivery(URI.create("https://attacker.example.net/hook"), REFERENCE);
    NotificationDelivery unsigned =
        delivery(URI.create("https://merchant.example.com/hook"), "UNKNOWN_REFERENCE");

    DeliveryResult destination = simulationSender(receiver).send(foreign);
    DeliveryResult key = simulationSender(receiver).send(unsigned);

    assertThat(destination.failure()).contains(FailureCategory.DESTINATION_REJECTED);
    assertThat(key.failure()).contains(FailureCategory.SIGNING_KEY_UNAVAILABLE);
    assertThat(hits).hasValue(0);
  }

  @Test
  void publicModeRefusesAllowlistedHostsThatResolvePrivately() throws IOException {
    InetAddress internal = InetAddress.getByName("10.0.0.7");
    InetAddress loopback = InetAddress.getLoopbackAddress();

    DeliveryResult toInternal = publicSender(internal).send(delivery());
    DeliveryResult toLoopback = publicSender(loopback).send(delivery());

    assertThat(toInternal.failure()).contains(FailureCategory.DESTINATION_REJECTED);
    assertThat(toLoopback.failure()).contains(FailureCategory.DESTINATION_REJECTED);
    assertThat(hits).hasValue(0);
  }

  private RestClientMerchantWebhookSender simulationSender(URI target) {
    PublicAddressResolver resolver =
        new PublicAddressResolver(
            host ->
                new InetAddress[] {
                  InetAddress.getByAddress(host, InetAddress.getLoopbackAddress().getAddress())
                },
            Set.of("receiver.test"));
    return new RestClientMerchantWebhookSender(
        SafeWebhookClients.create(resolver, Duration.ofMillis(500), Duration.ofMillis(300)),
        new ExactHttpsWebhookDestinations(Set.of("merchant.example.com")),
        Map.of(REFERENCE, KEY),
        Optional.of(target));
  }

  private RestClientMerchantWebhookSender publicSender(InetAddress answer) {
    PublicAddressResolver resolver =
        new PublicAddressResolver(host -> new InetAddress[] {answer}, Set.of());
    return new RestClientMerchantWebhookSender(
        SafeWebhookClients.create(resolver, Duration.ofMillis(500), Duration.ofMillis(300)),
        new ExactHttpsWebhookDestinations(Set.of("merchant.example.com")),
        Map.of(REFERENCE, KEY),
        Optional.empty());
  }

  private URI path(String path) {
    return URI.create("http://receiver.test:" + port() + path);
  }

  private int port() {
    return server.getAddress().getPort();
  }

  private void receive(HttpExchange exchange) throws IOException {
    hits.incrementAndGet();
    received.set(
        new Received(
            exchange.getRequestBody().readAllBytes(),
            exchange.getRequestHeaders().getFirst("X-Notification-Id"),
            exchange.getRequestHeaders().getFirst("X-TumiPay-Signature"),
            exchange.getRequestHeaders().getFirst("Content-Type")));
    respond(exchange, status.get(), null);
  }

  private void unsupportedEncoding(HttpExchange exchange) throws IOException {
    exchange.getRequestBody().readAllBytes();
    acceptedEncodings.add(exchange.getRequestHeaders().getFirst("Accept-Encoding"));
    byte[] body = "not-really-compressed".getBytes(StandardCharsets.US_ASCII);
    exchange.getResponseHeaders().add("Content-Encoding", "x-unsupported");
    exchange.sendResponseHeaders(200, body.length);
    exchange.getResponseBody().write(body);
    exchange.close();
  }

  private void slow(HttpExchange exchange) throws IOException {
    try {
      release.await(3, TimeUnit.SECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
    respond(exchange, 200, null);
  }

  private static void respond(HttpExchange exchange, int code, String location) throws IOException {
    if (location != null) {
      exchange.getResponseHeaders().add("Location", location);
    }
    exchange.sendResponseHeaders(code, -1);
    exchange.close();
  }

  private static String expectedSignature(byte[] body) throws GeneralSecurityException {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
    return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
  }

  private static NotificationDelivery delivery() {
    return delivery(URI.create("https://merchant.example.com/tumipay/events"), REFERENCE);
  }

  private static NotificationDelivery delivery(URI destination, String reference) {
    return new NotificationDelivery(
        UUID.fromString("55555555-5555-4555-8555-555555555555"),
        UUID.fromString("22222222-2222-4222-8222-222222222222"),
        5,
        destination,
        reference,
        PAYLOAD,
        1,
        1);
  }

  private record Received(
      byte[] body, String notificationId, String signature, String contentType) {}
}
