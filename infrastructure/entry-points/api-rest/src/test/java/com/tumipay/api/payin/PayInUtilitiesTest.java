package com.tumipay.api.payin;

import static com.tumipay.api.payin.PayInHttpFixture.ID;
import static com.tumipay.api.payin.PayInHttpFixture.NOW;
import static com.tumipay.api.payin.PayInHttpFixture.TRANSFER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.CreationProblem;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.TransferPage;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

class PayInUtilitiesTest {
  @Test
  void replyDefensivelyCopiesInputAndOutput() {
    byte[] source = {1, 2, 3};
    CreationReplies.Reply reply = new CreationReplies.Reply(201, source);
    source[0] = 9;
    byte[] returned = reply.body();
    returned[1] = 9;
    assertThat(reply.body()).containsExactly(1, 2, 3);
  }

  @Test
  void mapsDeterministicPermanentFailureAndPiiFreeNotification() throws Exception {
    ObjectMapper mapper = new ObjectMapper();
    byte[] first = mapper.writeValueAsBytes(PayInApiMapper.permanentFailure(ID));
    assertThat(mapper.writeValueAsBytes(PayInApiMapper.permanentFailure(ID))).isEqualTo(first);
    JsonNode failure = mapper.readTree(first);
    assertThat(failure.get("response_code").asText()).isEqualTo("110");
    assertThat(failure.get("payload").get("correlation_id").asText()).isEqualTo(ID.toString());
    PayInChange change = PayInHttpFixture.allocated();
    JsonNode notification =
        mapper.valueToTree(
            PayInApiMapper.notification(
                TRANSFER, change.payIn().snapshot(), change.transitions().getFirst()));
    assertThat(notification.size()).isEqualTo(10);
    assertThat(notification.get("notification_id").asText()).isEqualTo(TRANSFER.toString());
    assertThat(notification.get("state").asText()).isEqualTo("AWAITING_PAYMENT");
    assertThat(notification.get("financial_effect").asText()).isEqualTo("NONE");
    assertThat(notification.toString())
        .doesNotContain("payer", "merchant_id", "webhook", "document");
  }

  @Test
  void expiredAndFailedInstructionsNeverInvitePayment() {
    PayInChange expired = PayInHttpFixture.allocated().payIn().expire(NOW.plusSeconds(1800));
    PayInChange failed = PayInHttpFixture.created().payIn().failPermanently(NOW.plusSeconds(1));
    assertThat(PayInApiMapper.creation(expired.payIn().snapshot()).payload().paymentInstructions())
        .contains("Simulation only", "Do not pay", "Never send real funds");
    assertThat(PayInApiMapper.creation(failed.payIn().snapshot()).payload().paymentInstructions())
        .contains("Do not pay");
  }

  @Test
  void cursorsRoundTripAndAreParentScoped() {
    HistoryPage.Cursor history = new HistoryPage.Cursor(ID, Long.MAX_VALUE);
    TransferPage.Cursor transfer = new TransferPage.Cursor(ID, NOW, TRANSFER);
    assertThat(PayInCursorCodec.history(PayInCursorCodec.encode(history), ID)).contains(history);
    assertThat(PayInCursorCodec.transfers(PayInCursorCodec.encode(transfer), ID))
        .contains(transfer);
    assertThat(PayInCursorCodec.history(null, ID)).isEqualTo(Optional.empty());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "=",
        "%%%unsafe",
        "a",
        "eA",
        "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
      })
  void rejectsMalformedOrOversizedCursors(String value) {
    assertThatThrownBy(() -> PayInCursorCodec.history(value, ID))
        .isInstanceOf(CreationProblem.class);
    assertThatThrownBy(() -> PayInCursorCodec.transfers(value, ID))
        .isInstanceOf(CreationProblem.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-1", "9223372036854775808", "x", "01", "+1"})
  void rejectsInvalidHistoryPositions(String position) {
    String value =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(("h1|" + ID + "|" + position).getBytes(StandardCharsets.UTF_8));
    assertThatThrownBy(() -> PayInCursorCodec.history(value, ID))
        .isInstanceOf(CreationProblem.class);
  }

  @Test
  void defaultsArePureAndWalletIsNormalized() throws Exception {
    MockHttpServletRequest request =
        request(
            PayInHttpFixture.BODY.replace(
                "\"email\":\"payer@example.com\"",
                "\"email\":\"payer@example.com\",\"declared_wallet\":\"0x"
                    + "A".repeat(40)
                    + "\""));
    CreationDetails details = CreationJsonReader.read(request);
    assertThat(details.description()).isEmpty();
    assertThat(details.metadata()).isEmpty();
    assertThat(details.expirationMinutes().isEmpty()).isTrue();
    assertThat(details.payer().declaredWallet()).contains("0x" + "a".repeat(40));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "t1|not-a-time|44444444-4444-4444-8444-444444444444",
        "t1|2026-12-18T12:00:00Z|1-1-1-1-1",
        "t2|2026-12-18T12:00:00Z|44444444-4444-4444-8444-444444444444"
      })
  void rejectsInvalidTransferPositionAndUnknownVersion(String suffix) {
    String[] parts = suffix.split("\\|");
    String value =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(
                (parts[0] + "|" + ID + "|" + parts[1] + "|" + parts[2])
                    .getBytes(StandardCharsets.UTF_8));
    assertThatThrownBy(() -> PayInCursorCodec.transfers(value, ID))
        .isInstanceOf(CreationProblem.class);
  }

  @Test
  void acceptsExactByteLimitAndRejectsOversizedUnknownLengthStream() throws Exception {
    String padded =
        PayInHttpFixture.BODY
            + " ".repeat(32768 - PayInHttpFixture.BODY.getBytes(StandardCharsets.UTF_8).length);
    assertThat(CreationJsonReader.read(request(padded))).isEqualTo(PayInHttpFixture.details());
    MockHttpServletRequest unknownLength =
        new MockHttpServletRequest() {
          @Override
          public long getContentLengthLong() {
            return -1;
          }
        };
    unknownLength.setContentType("application/json");
    unknownLength.setContent(" ".repeat(32769).getBytes(StandardCharsets.UTF_8));
    assertThatThrownBy(() -> CreationJsonReader.read(unknownLength))
        .isInstanceOfSatisfying(
            PayInRequestProblem.class,
            (PayInRequestProblem problem) -> assertThat(problem.status()).isEqualTo(413));
  }

  @Test
  void allowsOnlyExactConfiguredHttpsPublicHostAnd443() {
    ExactHttpsWebhookDestinations policy =
        new ExactHttpsWebhookDestinations(Set.of("merchant.example.com"));
    policy.requireAllowed(URI.create("https://merchant.example.com/events?synthetic=true"));
    policy.requireAllowed(URI.create("https://MERCHANT.EXAMPLE.COM:443/events"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://merchant.example.com/events",
        "https://other.example.com/events",
        "https://merchant.example.com.attacker.com",
        "https://user@merchant.example.com/events",
        "https://merchant.example.com/events#fragment",
        "https://merchant.example.com:444/events",
        "https://localhost/events",
        "https://127.0.0.1/events",
        "https://[::1]/events",
        "https://merchant.example.com./events",
        "https://sub.merchant.example.com/events",
        "https://merchant.example.com@127.0.0.1/events"
      })
  void rejectsUnsafeOrNonExactDestinations(String destination) {
    ExactHttpsWebhookDestinations policy =
        new ExactHttpsWebhookDestinations(Set.of("merchant.example.com"));
    assertThatThrownBy(() -> policy.requireAllowed(URI.create(destination)))
        .isInstanceOf(CreationProblem.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "localhost",
        "127.0.0.1",
        "[::1]",
        "*.example.com",
        "a.localhost",
        "example.com.",
        "https://example.com"
      })
  void rejectsUnsafeOperatorHostConfiguration(String host) {
    assertThatThrownBy(() -> new ExactHttpsWebhookDestinations(Set.of(host)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static MockHttpServletRequest request(String body) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setContentType("application/json");
    request.setContent(body.getBytes(StandardCharsets.UTF_8));
    return request;
  }
}
