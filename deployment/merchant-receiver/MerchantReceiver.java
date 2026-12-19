import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class MerchantReceiver {

  private static final int MAX_BODY_BYTES = 32768;
  private static final int MAX_STORED = 10000;

  private final byte[] secret;
  private final Map<String, String> notifications = new LinkedHashMap<>();
  private int duplicates;
  private int rejectedSignatures;
  private int failuresInjected;
  private int failuresRemaining;
  private int failureStatus = 503;

  private MerchantReceiver(byte[] secret) {
    this.secret = secret.clone();
  }

  public static void main(String[] arguments) throws IOException {
    String configured = System.getenv("MERCHANT_WEBHOOK_SECRET");
    if (configured == null || configured.getBytes(StandardCharsets.UTF_8).length < 32) {
      throw new IllegalStateException("MERCHANT_WEBHOOK_SECRET must contain at least 32 bytes");
    }
    MerchantReceiver receiver = new MerchantReceiver(configured.getBytes(StandardCharsets.UTF_8));
    HttpServer server = HttpServer.create(new InetSocketAddress(8090), 50);
    server.createContext("/notifications", receiver::notifications);
    server.createContext("/control/failures", receiver::failures);
    server.createContext("/control/reset", receiver::reset);
    server.setExecutor(Executors.newFixedThreadPool(4));
    server.start();
  }

  private void notifications(HttpExchange exchange) throws IOException {
    switch (exchange.getRequestMethod()) {
      case "POST" -> receive(exchange);
      case "GET" -> respond(exchange, 200, summary());
      default -> respond(exchange, 405, "");
    }
  }

  private void receive(HttpExchange exchange) throws IOException {
    byte[] body = bounded(exchange.getRequestBody());
    if (body.length > MAX_BODY_BYTES) {
      respond(exchange, 413, "");
      return;
    }
    String id = exchange.getRequestHeaders().getFirst("X-Notification-Id");
    String signature = exchange.getRequestHeaders().getFirst("X-TumiPay-Signature");
    respond(exchange, decide(id, signature, body), "");
  }

  private synchronized int decide(String id, String signature, byte[] body) {
    if (id == null || !validSignature(signature, body)) {
      rejectedSignatures++;
      return 401;
    }
    if (failuresRemaining > 0) {
      failuresRemaining--;
      failuresInjected++;
      return failureStatus;
    }
    if (notifications.containsKey(id)) {
      duplicates++;
      return 200;
    }
    if (notifications.size() >= MAX_STORED) {
      return 507;
    }
    notifications.put(id, new String(body, StandardCharsets.UTF_8));
    return 200;
  }

  private void failures(HttpExchange exchange) throws IOException {
    String query = exchange.getRequestURI().getRawQuery();
    if (!"POST".equals(exchange.getRequestMethod()) || query == null
        || !query.matches("count=[0-9]{1,3}&status=[1-5][0-9]{2}")) {
      respond(exchange, 400, "");
      return;
    }
    String[] values = query.replace("count=", "").replace("status=", "").split("&");
    synchronized (this) {
      failuresRemaining = Integer.parseInt(values[0]);
      failureStatus = Integer.parseInt(values[1]);
    }
    respond(exchange, 204, "");
  }

  private void reset(HttpExchange exchange) throws IOException {
    if (!"POST".equals(exchange.getRequestMethod())) {
      respond(exchange, 405, "");
      return;
    }
    synchronized (this) {
      notifications.clear();
      duplicates = 0;
      rejectedSignatures = 0;
      failuresInjected = 0;
      failuresRemaining = 0;
    }
    respond(exchange, 204, "");
  }

  private synchronized String summary() {
    List<String> bodies = new ArrayList<>(notifications.values());
    return "{\"accepted\":" + notifications.size()
        + ",\"duplicates\":" + duplicates
        + ",\"rejected_signatures\":" + rejectedSignatures
        + ",\"failures_injected\":" + failuresInjected
        + ",\"failures_remaining\":" + failuresRemaining
        + ",\"notifications\":[" + String.join(",", bodies) + "]}";
  }

  private boolean validSignature(String received, byte[] body) {
    if (received == null || !received.matches("sha256=[0-9a-f]{64}")) {
      return false;
    }
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret, "HmacSHA256"));
      String expected = "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
      return MessageDigest.isEqual(
          expected.getBytes(StandardCharsets.US_ASCII),
          received.getBytes(StandardCharsets.US_ASCII));
    } catch (GeneralSecurityException exception) {
      return false;
    }
  }

  private static byte[] bounded(InputStream body) throws IOException {
    try (InputStream stream = body) {
      return stream.readNBytes(MAX_BODY_BYTES + 1);
    }
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
    if (bytes.length > 0) {
      exchange.getResponseBody().write(bytes);
    }
    exchange.close();
  }
}
