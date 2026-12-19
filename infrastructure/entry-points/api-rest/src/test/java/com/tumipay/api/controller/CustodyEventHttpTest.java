package com.tumipay.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tumipay.api.exception.ApiExceptionHandler;
import com.tumipay.api.fixture.CapturedLogs;
import com.tumipay.api.fixture.StrictJson;
import com.tumipay.api.security.CustodySignatureAdvice;
import com.tumipay.api.security.CustodySignatureVerifier;
import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.custodyevent.ReceivedCustodyEvent;
import com.tumipay.model.custodyevent.gateways.CustodyEventRepository;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

class CustodyEventHttpTest {

  private static final String URL = "/api/v1/custody/events";
  private static final byte[] SECRET =
      "synthetic-custody-webhook-secret-0001".getBytes(StandardCharsets.UTF_8);
  private static final Instant NOW = Instant.parse("2026-12-18T12:05:00Z");
  private static final UUID RECEIPT = UUID.fromString("33333333-3333-4333-8333-333333333333");
  private static final AssetDeployment USDC =
      new AssetDeployment(
          UUID.fromString("00000000-0000-4000-8000-000000000001"),
          "USDC",
          "ETHEREUM",
          "0x0000000000000000000000000000000000000001",
          1,
          6,
          new MinorUnits(MinorUnits.MAX_VALUE));
  private static final String EVENT =
      """
      {"event_id":"synthetic-event-001","event_type":"TRANSFER_DETECTED","network_code":"ETHEREUM",
      "tx_hash":"0xAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","log_index":0,
      "from_address":"0x1111111111111111111111111111111111111111",
      "to_address":"0x2222222222222222222222222222222222222222","asset_code":"USDC",
      "amount":"100000000","block_number":"100","confirmations":3,
      "occurred_at":"2026-12-18T12:01:00Z","event_at":"2026-12-18T07:02:00-05:00"}
      """;

  private final CustodyEventRepository repository = mock(CustodyEventRepository.class);
  private final AssetRegistry assets = mock(AssetRegistry.class);
  private final ArgumentCaptor<ReceivedCustodyEvent> received =
      ArgumentCaptor.forClass(ReceivedCustodyEvent.class);
  private ValidatorFactory validation;
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    validation = Validation.buildDefaultValidatorFactory();
    CustodyEventController controller =
        new CustodyEventController(
            new IngestCustodyEventUseCase(
                repository, assets, Clock.fixed(NOW, ZoneOffset.UTC), "SIMULATED_CUSTODY"));
    mvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setValidator(new SpringValidatorAdapter(validation.getValidator()))
            .setControllerAdvice(
                new CustodySignatureAdvice(new CustodySignatureVerifier(SECRET)),
                new ApiExceptionHandler())
            .setMessageConverters(StrictJson.converters())
            .build();
  }

  @AfterEach
  void closeValidation() {
    validation.close();
  }

  @Test
  void acceptsAuthenticatedEventWithItsDurableReceipt() throws Exception {
    when(assets.findActiveDeployments("ETHEREUM")).thenReturn(List.of(USDC));
    when(repository.accept(received.capture()))
        .thenReturn(receipt(CustodyReceipt.Outcome.ACCEPTED));

    mvc.perform(signed(EVENT))
        .andExpect(status().isAccepted())
        .andExpect(
            content()
                .string(
                    "{\"response_code\":\"000\",\"response_message\":\"Successful operation\","
                        + "\"payload\":{\"receipt_id\":\"33333333-3333-4333-8333-333333333333\","
                        + "\"event_id\":\"synthetic-event-001\","
                        + "\"accepted_at\":\"2026-12-18T12:05:00Z\"}}"));

    ReceivedCustodyEvent stored = received.getValue();
    assertThat(stored.body()).isEqualTo(EVENT.getBytes(StandardCharsets.UTF_8));
    assertThat(stored.deployment()).contains(USDC);
    assertThat(stored.event().identity().transactionHash()).isEqualTo("0x" + "a".repeat(64));
    assertThat(stored.event().eventAt()).isEqualTo(Instant.parse("2026-12-18T12:02:00Z"));
  }

  @Test
  void logsTheReceiptAndTransferIdentityWithoutEventContent() throws Exception {
    when(assets.findActiveDeployments("ETHEREUM")).thenReturn(List.of(USDC));
    when(repository.accept(received.capture()))
        .thenReturn(receipt(CustodyReceipt.Outcome.ACCEPTED));

    try (CapturedLogs logs = new CapturedLogs(CustodyEventController.class)) {
      mvc.perform(signed(EVENT)).andExpect(status().isAccepted());

      assertThat(logs.events())
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.getFormattedMessage()).isEqualTo("Custody event received");
                assertThat(CapturedLogs.fields(event))
                    .containsExactlyInAnyOrderEntriesOf(
                        Map.of(
                            "receipt_id",
                            RECEIPT,
                            "network_code",
                            "ETHEREUM",
                            "tx_hash",
                            "0x" + "a".repeat(64),
                            "log_index",
                            0,
                            "outcome",
                            CustodyReceipt.Outcome.ACCEPTED));
              });
    }
  }

  @Test
  void replayedEventReturnsTheOriginalReceipt() throws Exception {
    when(assets.findActiveDeployments("ETHEREUM")).thenReturn(List.of(USDC));
    when(repository.accept(received.capture()))
        .thenReturn(receipt(CustodyReceipt.Outcome.REPLAYED));

    mvc.perform(signed(EVENT))
        .andExpect(status().isAccepted())
        .andExpect(content().string(containsString(RECEIPT.toString())));
  }

  @Test
  void changedBytesForAKnownEventReturnProviderConflict() throws Exception {
    when(assets.findActiveDeployments("ETHEREUM")).thenReturn(List.of(USDC));
    when(repository.accept(received.capture()))
        .thenReturn(receipt(CustodyReceipt.Outcome.CONFLICT));

    mvc.perform(signed(EVENT))
        .andExpect(status().isConflict())
        .andExpect(content().string(containsString("\"response_code\":\"108\"")));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "sha256=",
        "sha1=0000000000000000000000000000000000000000",
        "sha256=ABCDEF0000000000000000000000000000000000000000000000000000000000",
        "sha256=0000000000000000000000000000000000000000000000000000000000000000"
      })
  void rejectsMissingMalformedOrIncorrectSignaturesWithoutStoring(String signature)
      throws Exception {
    MockHttpServletRequestBuilder request = request(EVENT);
    if (!signature.isEmpty()) {
      request.header("X-Custody-Signature", signature);
    }

    mvc.perform(request)
        .andExpect(status().isUnauthorized())
        .andExpect(content().string(containsString("\"response_code\":\"107\"")));
    verifyNoInteractions(repository, assets);
  }

  @Test
  void signatureCoversExactBytesSoReformattedBodyIsRejected() throws Exception {
    String signature = signatureOf(EVENT.getBytes(StandardCharsets.UTF_8));

    mvc.perform(request(EVENT.strip() + " ").header("X-Custody-Signature", signature))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(repository);
  }

  @Test
  void rejectsOversizedBodyBeforeAuthentication() throws Exception {
    mvc.perform(request(" ".repeat(32769)))
        .andExpect(status().isPayloadTooLarge())
        .andExpect(content().string(containsString("\"response_code\":\"113\"")));
    verifyNoInteractions(repository);
  }

  @Test
  void rejectsCompressedOrNonJsonRepresentations() throws Exception {
    mvc.perform(signed(EVENT).header("Content-Encoding", "gzip"))
        .andExpect(status().isUnsupportedMediaType());
    mvc.perform(signed(EVENT).contentType(MediaType.TEXT_PLAIN))
        .andExpect(status().isUnsupportedMediaType());
    verifyNoInteractions(repository);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "\"tx_hash\":\"0xAAAA",
        "\"log_index\":0,|\"log_index\":\"0\",",
        "\"amount\":\"100000000\"|\"amount\":\"0100\"",
        "\"confirmations\":3|\"confirmations\":-1",
        "\"event_type\":\"TRANSFER_DETECTED\"|\"event_type\":\"SETTLED\"",
        "\"asset_code\":\"USDC\",|\"asset_code\":\"USDC\",\"unexpected\":1,"
      })
  void rejectsStructurallyInvalidAuthenticatedEvents(String replacement) throws Exception {
    String[] parts = replacement.split("\\|");
    String body =
        parts.length == 2
            ? EVENT.replace(parts[0], parts[1])
            : EVENT.replace(parts[0], "\"tx_hash\":\"0xZZZZ");

    mvc.perform(signed(body))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("\"response_code\":\"100\"")));
    verifyNoInteractions(repository);
  }

  @Test
  void emptyBodyIsAuthenticatedBeforeItIsRejectedAsInvalid() throws Exception {
    mvc.perform(request("")).andExpect(status().isUnauthorized());
    mvc.perform(signed(""))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("\"response_code\":\"100\"")));
    verifyNoInteractions(repository);
  }

  @Test
  void namesOnlyTheFirstInvalidFieldInNaturalOrder() throws Exception {
    String body =
        EVENT
            .replace("\"event_type\":\"TRANSFER_DETECTED\"", "\"event_type\":\"SETTLED\"")
            .replace("\"confirmations\":3", "\"confirmations\":-1");

    mvc.perform(signed(body))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("\"fields\":[\"confirmations\"]")));
    verifyNoInteractions(repository);
  }

  @Test
  void blockNumberBeyondTheSignedRangeIsAnInvalidField() throws Exception {
    String body =
        EVENT.replace("\"block_number\":\"100\"", "\"block_number\":\"9999999999999999999\"");

    mvc.perform(signed(body))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("\"fields\":[\"block_number\"]")));
    verifyNoInteractions(repository);
  }

  @Test
  void namesTheInvalidFieldWithoutEchoingItsValue() throws Exception {
    String body = EVENT.replace("\"amount\":\"100000000\"", "\"amount\":\"12.5\"");

    mvc.perform(signed(body))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("\"fields\":[\"amount\"]")))
        .andExpect(content().string(org.hamcrest.Matchers.not(containsString("12.5"))));
  }

  @Test
  void rejectsTransferOccurringAfterItsObservationOrFarFutureEvents() throws Exception {
    String inverted =
        EVENT.replace(
            "\"occurred_at\":\"2026-12-18T12:01:00Z\"", "\"occurred_at\":\"2026-12-18T12:03:00Z\"");
    String future =
        EVENT.replace(
            "\"event_at\":\"2026-12-18T07:02:00-05:00\"", "\"event_at\":\"2026-12-18T12:06:01Z\"");

    mvc.perform(signed(inverted)).andExpect(status().isBadRequest());
    mvc.perform(signed(future)).andExpect(status().isBadRequest());
    verifyNoInteractions(repository);
  }

  @Test
  void storageFailureIsNeverAcknowledged() throws Exception {
    when(assets.findActiveDeployments("ETHEREUM")).thenReturn(List.of(USDC));
    when(repository.accept(received.capture()))
        .thenThrow(new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE));

    mvc.perform(signed(EVENT))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().string(containsString("\"response_code\":\"111\"")));
  }

  @Test
  void acceptsUnregisteredNetworkForQuarantine() throws Exception {
    String solana = EVENT.replace("\"network_code\":\"ETHEREUM\"", "\"network_code\":\"SOLANA\"");
    when(assets.findActiveDeployments("SOLANA")).thenReturn(List.of());
    when(repository.accept(received.capture()))
        .thenReturn(receipt(CustodyReceipt.Outcome.ACCEPTED));

    mvc.perform(signed(solana)).andExpect(status().isAccepted());

    assertThat(received.getValue().deployment()).isEmpty();
  }

  @Test
  void rejectsShortWebhookSecrets() {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> new CustodySignatureVerifier(new byte[31]))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static CustodyReceipt receipt(CustodyReceipt.Outcome outcome) {
    return new CustodyReceipt(RECEIPT, "synthetic-event-001", NOW, outcome);
  }

  private static MockHttpServletRequestBuilder request(String body) {
    return post(URL).contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private static MockHttpServletRequestBuilder signed(String body) {
    return request(body)
        .header("X-Custody-Signature", signatureOf(body.getBytes(StandardCharsets.UTF_8)));
  }

  private static String signatureOf(byte[] body) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(SECRET, "HmacSHA256"));
      return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
