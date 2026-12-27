package com.tumipay.api.controller;

import static com.tumipay.api.fixture.PayInHttpFixture.BODY;
import static com.tumipay.api.fixture.PayInHttpFixture.ID;
import static com.tumipay.api.fixture.PayInHttpFixture.MERCHANT;
import static com.tumipay.api.fixture.PayInHttpFixture.URL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tumipay.api.exception.ApiExceptionHandler;
import com.tumipay.api.filter.CorrelationIdFilter;
import com.tumipay.api.fixture.CapturedLogs;
import com.tumipay.api.fixture.PayInHttpFixture;
import com.tumipay.api.fixture.StrictJson;
import com.tumipay.api.response.CreationReplies;
import com.tumipay.api.response.CreationReply;
import com.tumipay.api.validation.DeclaredQueryInterceptor;
import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.creation.AllocationClaim;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.model.creation.CreationRecord;
import com.tumipay.model.creation.NewPayIn;
import com.tumipay.model.creation.gateways.CreationStore;
import com.tumipay.model.merchant.gateways.MerchantDirectory;
import com.tumipay.model.merchant.gateways.WebhookDestinations;
import com.tumipay.model.payin.gateways.CustodyProvider;
import com.tumipay.model.payin.gateways.PayInReadStore;
import com.tumipay.usecase.allocatedepositaddress.AllocateDepositAddressUseCase;
import com.tumipay.usecase.createpayin.CreatePayInUseCase;
import com.tumipay.usecase.querypayin.QueryPayInUseCase;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class PayInCreationHttpTest {
  private final CreationStore store = mock(CreationStore.class);
  private final AssetRegistry assets = mock(AssetRegistry.class);
  private final MerchantDirectory merchants = mock(MerchantDirectory.class);
  private final WebhookDestinations destinations = mock(WebhookDestinations.class);
  private final CustodyProvider provider = mock(CustodyProvider.class);
  private final CreationReplies replies = mock(CreationReplies.class);
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    CreatePayInUseCase creation =
        new CreatePayInUseCase(
            store,
            assets,
            merchants,
            destinations,
            new AllocateDepositAddressUseCase(store, provider, PayInHttpFixture.CLOCK),
            PayInHttpFixture.CLOCK,
            () -> ID,
            30);
    mvc =
        MockMvcBuilders.standaloneSetup(
                new PayInController(
                    creation, new QueryPayInUseCase(mock(PayInReadStore.class)), replies))
            .setControllerAdvice(new ApiExceptionHandler())
            .setMessageConverters(StrictJson.converters())
            .addFilters(new CorrelationIdFilter())
            .addInterceptors(new DeclaredQueryInterceptor())
            .build();
  }

  @ParameterizedTest
  @ValueSource(ints = {201, 502})
  void replaysExactPersistedBytesWithoutCurrentAllowlistLookup(int statusCode) throws Exception {
    CreationRecord.Status outcome =
        statusCode == 201
            ? CreationRecord.Status.ALLOCATED
            : CreationRecord.Status.PERMANENT_FAILURE;
    byte[] persisted =
        (" { \"stored\" : " + statusCode + ", \"unchanged\":true }\n")
            .getBytes(StandardCharsets.UTF_8);
    when(store.find(MERCHANT, "synthetic-key"))
        .thenReturn(Optional.of(PayInHttpFixture.record(outcome)));
    when(replies.find(ID)).thenReturn(new CreationReply(statusCode, persisted));
    MvcResult result =
        mvc.perform(request(BODY).contentType("application/json;charset=UTF-8"))
            .andExpect(status().is(statusCode))
            .andExpect(content().contentType("application/json"))
            .andExpect(content().bytes(persisted))
            .andReturn();
    if (statusCode == 201) {
      assertThat(result.getResponse().getHeader("Location")).isEqualTo(URL + "/" + ID);
    } else {
      assertThat(result.getResponse().containsHeader("Location")).isFalse();
    }
    verifyNoInteractions(assets, merchants, destinations, provider);
  }

  @Test
  void logsTheOrderIdentifierWithoutPayerData() throws Exception {
    when(store.find(MERCHANT, "synthetic-key"))
        .thenReturn(Optional.of(PayInHttpFixture.record(CreationRecord.Status.ALLOCATED)));
    when(replies.find(ID))
        .thenReturn(new CreationReply(201, "{}".getBytes(StandardCharsets.UTF_8)));

    try (CapturedLogs logs = new CapturedLogs(PayInController.class)) {
      mvc.perform(request(BODY)).andExpect(status().isCreated());

      assertThat(logs.events())
          .singleElement()
          .satisfies(
              event -> {
                assertThat(CapturedLogs.fields(event))
                    .containsExactlyInAnyOrderEntriesOf(
                        Map.of(
                            "pay_in_id", ID, "creation_status", CreationOutcome.Status.ALLOCATED));
                assertThat(event.getFormattedMessage())
                    .doesNotContain("Synthetic Payer", "payer@example.com");
              });
    }
  }

  @ParameterizedTest
  @MethodSource("invalidBodies")
  void rejectsMalformedStructuralAndCoercedBodiesBeforePorts(String body) throws Exception {
    MvcResult result = mvc.perform(request(body)).andExpect(status().isBadRequest()).andReturn();
    assertThat(
            new ObjectMapper()
                .readTree(result.getResponse().getContentAsByteArray())
                .get("response_code")
                .asText())
        .isEqualTo("100");
    assertThat(result.getResponse().getContentAsString())
        .doesNotContain("Synthetic Payer", "payer@example.com", "TEST-001");
    verifyNoInteractions(store, replies, assets, merchants, destinations, provider);
  }

  @ParameterizedTest
  @MethodSource("unstorableText")
  void rejectsTextPostgreSqlCannotStoreBeforePorts(String body) throws Exception {
    mvc.perform(request(body))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("\"response_code\":\"100\"")));
    verifyNoInteractions(store, replies, assets, merchants, destinations, provider);
  }

  static Stream<String> unstorableText() {
    return Stream.of(
        BODY.replace("synthetic-order", "synthetic\\u0000order"),
        BODY.replace("Synthetic Payer", "Synthetic \\ud800Payer"),
        BODY.replace("Synthetic Payer", "Synthetic \\udc00Payer"),
        BODY.replace("\"payer\":{", "\"metadata\":{\"key\\u0000\":\"value\"},\"payer\":{"));
  }

  @Test
  void rejectsMalformedUtf8BytesBeforePorts() throws Exception {
    byte[] valid = BODY.getBytes(StandardCharsets.UTF_8);
    byte[] malformed = Arrays.copyOf(valid, valid.length);
    int position = BODY.indexOf("Synthetic Payer");
    malformed[position] = (byte) 0xC3;
    malformed[position + 1] = (byte) 0x28;

    mvc.perform(
            post(URL)
                .contentType("application/json")
                .header("Idempotency-Key", "synthetic-key")
                .content(malformed))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(store, replies, assets, merchants, destinations, provider);
  }

  static Stream<String> invalidBodies() {
    return Stream.of(
        "",
        "{",
        "null",
        "[]",
        BODY + " {}",
        BODY + " true",
        BODY.replace("\"merchant_id\":", "\"unknown\":0,\"merchant_id\":"),
        BODY.replace("\"asset_code\":\"USDC\"", "\"asset_code\":\"USDC\",\"asset_code\":\"USDT\""),
        BODY.replace(
            "\"email\":\"payer@example.com\"",
            "\"email\":\"payer@example.com\",\"email\":\"duplicate@example.com\""),
        BODY.replace("\"payer\":{", "\"payer\":{\"unknown\":1,"),
        BODY.replace("\"payer\":{", "\"payer\":null,\"unused\":{"),
        BODY.replace("\"expected_amount\":\"100000000\"", "\"expected_amount\":100000000"),
        BODY.replace("\"asset_code\":\"USDC\"", "\"asset_code\":null"),
        BODY.replace("\"asset_code\":\"USDC\"", "\"asset_code\":true"),
        BODY.replace("\"asset_code\":\"USDC\"", "\"asset_code\":[]"),
        withExtra("\"description\":null"),
        withExtra("\"metadata\":null"),
        withExtra("\"metadata\":{\"key\":1}"),
        withExtra("\"metadata\":{\"key\":null}"),
        withExtra("\"metadata\":{\"key\":\"one\",\"key\":\"two\"}"),
        withExtra("\"expiration_minutes\":\"30\""),
        withExtra("\"expiration_minutes\":30.0"),
        withExtra("\"expiration_minutes\":null"),
        withExtra("\"expiration_minutes\":2147483648"),
        BODY.replace("\"email\":\"payer@example.com\"", "\"email\":null"),
        BODY.replace("\"client_order_id\":\"synthetic-order\",", ""),
        BODY.replace("11111111-1111-4111-8111-111111111111", "1-1-1-1-1"));
  }

  @ParameterizedTest
  @MethodSource("outOfBounds")
  void enforcesDeclaredFieldBounds(String body) throws Exception {
    mvc.perform(request(body)).andExpect(status().isBadRequest());
    verifyNoInteractions(store, replies);
  }

  @ParameterizedTest
  @ValueSource(strings = {"01", "1.5", "-1", "0"})
  void namesTheRejectedAmountField(String amount) throws Exception {
    mvc.perform(request(BODY.replace("\"100000000\"", "\"" + amount + "\"")))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("\"fields\":[\"expected_amount\"]")));
    verifyNoInteractions(store, replies);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "\"expected_amount\":\"100000000\"|\"expected_amount\":100000000|expected_amount",
        "\"email\":\"payer@example.com\"|\"email\":null|payer.email",
        "\"asset_code\":\"USDC\"|\"asset_code\":true|asset_code"
      })
  void namesTheFieldWithAWrongTypeOrExplicitNull(String original, String replacement, String field)
      throws Exception {
    mvc.perform(request(BODY.replace(original, replacement)))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("\"fields\":[\"" + field + "\"]")));
    verifyNoInteractions(store, replies);
  }

  static Stream<String> outOfBounds() {
    return Stream.of(
        withExtra("\"expiration_minutes\":0"),
        withExtra("\"expiration_minutes\":1441"),
        withExtra("\"description\":\"" + "x".repeat(513) + "\""),
        withExtra("\"metadata\":{\"" + "k".repeat(65) + "\":\"value\"}"),
        withExtra("\"metadata\":{\"key\":\"" + "x".repeat(257) + "\"}"),
        BODY.replace("synthetic-order", "x".repeat(129)),
        BODY.replace("payer@example.com", "invalid"),
        BODY.replace("\"country_code\":\"CO\"", "\"country_code\":\"XX\""),
        BODY.replace("\"expected_amount\":\"100000000\"", "\"expected_amount\":\"01\""),
        BODY.replace(
            "\"expected_amount\":\"100000000\"", "\"expected_amount\":\"" + "9".repeat(78) + "\""),
        BODY.replace("Synthetic Payer", "x".repeat(201)),
        BODY.replace("TEST-001", "x".repeat(65)),
        BODY.replace("SYNTHETIC", "x".repeat(33)),
        BODY.replace(
            "https://merchant.example.com/events",
            "https://merchant.example.com/" + "x".repeat(2048)));
  }

  @Test
  void rejectsOversizedBodyWithSafe413() throws Exception {
    MvcResult result =
        mvc.perform(request(" ".repeat(32769))).andExpect(status().isPayloadTooLarge()).andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"response_code\":\"113\"");
    verifyNoInteractions(store);
  }

  @Test
  void numberBeyondTheParserLimitIsAnInvalidRequestNotTooLarge() throws Exception {
    String body = "{\"expiration_minutes\":1" + "0".repeat(80) + "}";
    MvcResult result = mvc.perform(request(body)).andExpect(status().isBadRequest()).andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"response_code\":\"100\"");
    verifyNoInteractions(store);
  }

  @Test
  void rejectsNestedStructureWhereSchemaExpectsValueBeforeParserBound() throws Exception {
    String nested = "{\"metadata\":" + "[".repeat(8) + "]".repeat(8) + "}";
    MvcResult result = mvc.perform(request(nested)).andExpect(status().isBadRequest()).andReturn();
    assertThat(result.getResponse().getContentAsString())
        .contains("\"response_code\":\"100\"")
        .contains("\"fields\":[\"metadata\"]");
    verifyNoInteractions(store);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "text/plain",
        "application/problem+json",
        "application/json;charset=not-a-charset"
      })
  void rejectsUnsupportedMediaTypes(String mediaType) throws Exception {
    mvc.perform(request(BODY).contentType(mediaType)).andExpect(status().isUnsupportedMediaType());
    verifyNoInteractions(store);
  }

  @Test
  void reservesNewCreationWithPureOmittedDefaults() throws Exception {
    ArgumentCaptor<NewPayIn> reserved = ArgumentCaptor.forClass(NewPayIn.class);
    when(store.find(MERCHANT, "synthetic-key")).thenReturn(Optional.empty());
    when(merchants.exists(MERCHANT)).thenReturn(true);
    when(assets.findEnabled("USDC", "ETHEREUM")).thenReturn(Optional.of(PayInHttpFixture.asset()));
    when(store.reserve(reserved.capture()))
        .thenReturn(PayInHttpFixture.record(CreationRecord.Status.PENDING));
    when(store.claim(ID)).thenReturn(new AllocationClaim.Busy(1));
    mvc.perform(request(BODY)).andExpect(status().isConflict());
    assertThat(reserved.getValue().details()).isEqualTo(PayInHttpFixture.details());
    assertThat(reserved.getValue().expirationMinutes()).isEqualTo(30);
    verify(destinations).requireAllowed(PayInHttpFixture.details().webhookUrl());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "contains space", "x\nx"})
  void rejectsMalformedIdempotencyKeysBeforeStore(String key) throws Exception {
    mvc.perform(
            post(URL).contentType("application/json").header("Idempotency-Key", key).content(BODY))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(store);
  }

  @Test
  void rejectsQueryParametersBeforeCreatingAnything() throws Exception {
    MvcResult result =
        mvc.perform(request(BODY).queryParam("limit", "1"))
            .andExpect(status().isBadRequest())
            .andReturn();

    assertThat(result.getResponse().getContentAsString())
        .contains("\"response_code\":\"100\"", "\"fields\":[\"query\"]");
    verifyNoInteractions(store);
  }

  @Test
  void rejectsMissingAndOversizedKeys() throws Exception {
    mvc.perform(post(URL).contentType("application/json").content(BODY))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post(URL)
                .contentType("application/json")
                .header("Idempotency-Key", "x".repeat(129))
                .content(BODY))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(store);
  }

  @Test
  void rejectsTooManyMetadataProperties() throws Exception {
    String properties =
        IntStream.range(0, 21)
            .mapToObj((int index) -> "\"key" + index + "\":\"value\"")
            .collect(Collectors.joining(","));
    mvc.perform(request(withExtra("\"metadata\":{" + properties + "}")))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(store);
  }

  @Test
  void returnsBusyWithoutReadingPersistedReply() throws Exception {
    pending(new AllocationClaim.Busy(7));
    mvc.perform(request(BODY))
        .andExpect(status().isConflict())
        .andExpect(header().string("Retry-After", "7"))
        .andExpect(content().string(containsString("\"response_code\":\"105\"")));
    verifyNoInteractions(replies);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void returnsRetryableAndExhaustedReferencesWithoutPersistedReply(boolean exhausted)
      throws Exception {
    pending(new AllocationClaim.Deferred(9, exhausted));
    MvcResult result =
        mvc.perform(request(BODY))
            .andExpect(status().isServiceUnavailable())
            .andExpect(header().string("Retry-After", "9"))
            .andReturn();
    JsonNode json = new ObjectMapper().readTree(result.getResponse().getContentAsByteArray());
    assertThat(json.get("response_code").asText()).isEqualTo("109");
    assertThat(json.get("payload").get("pay_in_id").asText()).isEqualTo(ID.toString());
    verify(store).claim(ID);
    verifyNoInteractions(replies);
  }

  private void pending(AllocationClaim claim) {
    when(store.find(MERCHANT, "synthetic-key"))
        .thenReturn(Optional.of(PayInHttpFixture.record(CreationRecord.Status.PENDING)));
    when(store.claim(ID)).thenReturn(claim);
  }

  private static String withExtra(String property) {
    return BODY.replaceFirst("\\{", "{" + property + ",");
  }

  private static MockHttpServletRequestBuilder request(String body) {
    return post(URL)
        .contentType("application/json")
        .header("Idempotency-Key", "synthetic-key")
        .content(body);
  }
}
