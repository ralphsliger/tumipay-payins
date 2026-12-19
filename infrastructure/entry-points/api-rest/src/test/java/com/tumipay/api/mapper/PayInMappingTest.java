package com.tumipay.api.mapper;

import static com.tumipay.api.fixture.PayInHttpFixture.ID;
import static com.tumipay.api.fixture.PayInHttpFixture.NOW;
import static com.tumipay.api.fixture.PayInHttpFixture.TRANSFER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tumipay.api.fixture.PayInHttpFixture;
import com.tumipay.api.fixture.StrictJson;
import com.tumipay.api.request.CreatePayInRequest;
import com.tumipay.api.response.CreationReply;
import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.TransferPage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PayInMappingTest {

  private static final ObjectMapper STRICT_JSON = StrictJson.mapper();

  @Test
  void replyDefensivelyCopiesInputAndOutput() {
    byte[] source = {1, 2, 3};
    CreationReply reply = new CreationReply(201, source);
    source[0] = 9;
    byte[] returned = reply.body();
    returned[1] = 9;
    assertThat(reply.body()).containsExactly(1, 2, 3);
  }

  @Test
  void storedRepresentationsKeepTheirExactWireBytes() throws Exception {
    PayInChange change = PayInHttpFixture.allocated();
    assertThat(
            STRICT_JSON.writeValueAsString(PayInResponseMapper.creation(change.payIn().snapshot())))
        .isEqualTo(
            "{\"response_code\":\"000\",\"response_message\":\"Successful operation\",\"payload\":{\"pay_in_id\":\"22222222-2222-4222-8222-222222222222\",\"merchant_id\":\"11111111-1111-4111-8111-111111111111\",\"client_order_id\":\"synthetic-order\",\"state\":\"AWAITING_PAYMENT\",\"reasons\":[],\"deposit_address\":\"0x2222222222222222222222222222222222222222\",\"network_code\":\"ETHEREUM\",\"asset_code\":\"USDC\",\"expected_amount\":\"100000000\",\"decimals\":6,\"required_confirmations\":12,\"created_at\":\"2026-12-18T12:00:00Z\",\"expires_at\":\"2026-12-18T12:30:00Z\",\"payment_instructions\":\"Simulation only. Use synthetic test assets only. Never send real funds.\"}}");
    assertThat(STRICT_JSON.writeValueAsString(PayInResponseMapper.permanentFailure(ID)))
        .isEqualTo(
            "{\"response_code\":\"110\",\"response_message\":\"Custody allocation failed\",\"payload\":{\"error\":\"CUSTODY_PERMANENT_FAILURE\",\"correlation_id\":\"22222222-2222-4222-8222-222222222222\",\"pay_in_id\":\"22222222-2222-4222-8222-222222222222\",\"fields\":[]}}");
    assertThat(
            STRICT_JSON.writeValueAsString(
                PayInResponseMapper.notification(
                    TRANSFER, change.payIn().snapshot(), change.transitions().getFirst())))
        .isEqualTo(
            "{\"notification_id\":\"44444444-4444-4444-8444-444444444444\",\"pay_in_id\":\"22222222-2222-4222-8222-222222222222\",\"sequence\":2,\"state\":\"AWAITING_PAYMENT\",\"reasons\":[],\"occurred_at\":\"2026-12-18T12:00:01Z\",\"asset_code\":\"USDC\",\"expected_amount\":\"100000000\",\"decimals\":6,\"financial_effect\":\"NONE\"}");
  }

  @Test
  void mapsDeterministicPermanentFailureAndPiiFreeNotification() throws Exception {
    ObjectMapper mapper = STRICT_JSON;
    byte[] first = mapper.writeValueAsBytes(PayInResponseMapper.permanentFailure(ID));
    assertThat(mapper.writeValueAsBytes(PayInResponseMapper.permanentFailure(ID))).isEqualTo(first);
    JsonNode failure = mapper.readTree(first);
    assertThat(failure.get("response_code").asText()).isEqualTo("110");
    assertThat(failure.get("payload").get("correlation_id").asText()).isEqualTo(ID.toString());
    PayInChange change = PayInHttpFixture.allocated();
    JsonNode notification =
        mapper.valueToTree(
            PayInResponseMapper.notification(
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
    assertThat(
            PayInResponseMapper.creation(expired.payIn().snapshot())
                .payload()
                .paymentInstructions())
        .contains("Simulation only", "Do not pay", "Never send real funds");
    assertThat(
            PayInResponseMapper.creation(failed.payIn().snapshot()).payload().paymentInstructions())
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
        .isInstanceOf(ApplicationProblem.class);
    assertThatThrownBy(() -> PayInCursorCodec.transfers(value, ID))
        .isInstanceOf(ApplicationProblem.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-1", "9223372036854775808", "x", "01", "+1"})
  void rejectsInvalidHistoryPositions(String position) {
    String value =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(("h1|" + ID + "|" + position).getBytes(StandardCharsets.UTF_8));
    assertThatThrownBy(() -> PayInCursorCodec.history(value, ID))
        .isInstanceOf(ApplicationProblem.class);
  }

  @Test
  void defaultsArePureAndWalletIsNormalized() throws Exception {
    String body =
        PayInHttpFixture.BODY.replace(
            "\"email\":\"payer@example.com\"",
            "\"email\":\"payer@example.com\",\"declared_wallet\":\"0x" + "A".repeat(40) + "\"");
    CreationDetails details = details(body.getBytes(StandardCharsets.UTF_8));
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
        .isInstanceOf(ApplicationProblem.class);
  }

  @Test
  void acceptsExactByteLimitAndStopsReadingOversizedStreams() throws Exception {
    String padded =
        PayInHttpFixture.BODY
            + " ".repeat(32768 - PayInHttpFixture.BODY.getBytes(StandardCharsets.UTF_8).length);
    assertThat(details(padded.getBytes(StandardCharsets.UTF_8)))
        .isEqualTo(PayInHttpFixture.details());
    InputStream oversized =
        new ByteArrayInputStream((padded + " ").getBytes(StandardCharsets.UTF_8));
    assertThatThrownBy(() -> STRICT_JSON.readValue(oversized, CreatePayInRequest.class))
        .isInstanceOf(StreamConstraintsException.class);
  }

  private static CreationDetails details(byte[] body) throws IOException {
    return CreatePayInRequestMapper.toDetails(
        STRICT_JSON.readValue(body, CreatePayInRequest.class));
  }
}
