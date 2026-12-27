package com.tumipay.api.controller;

import static com.tumipay.api.fixture.PayInHttpFixture.ID;
import static com.tumipay.api.fixture.PayInHttpFixture.NOW;
import static com.tumipay.api.fixture.PayInHttpFixture.TRANSFER;
import static com.tumipay.api.fixture.PayInHttpFixture.URL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tumipay.api.exception.ApiExceptionHandler;
import com.tumipay.api.filter.CorrelationIdFilter;
import com.tumipay.api.fixture.PayInHttpFixture;
import com.tumipay.api.fixture.StrictJson;
import com.tumipay.api.mapper.PayInCursorCodec;
import com.tumipay.api.response.CreationReplies;
import com.tumipay.api.validation.DeclaredQueryInterceptor;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.payin.gateways.PayInReadStore;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.PayInDetails;
import com.tumipay.model.payin.query.TransferPage;
import com.tumipay.usecase.createpayin.CreatePayInUseCase;
import com.tumipay.usecase.querypayin.QueryPayInUseCase;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class PayInQueryHttpTest {
  private final PayInReadStore store = mock(PayInReadStore.class);
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    mvc =
        MockMvcBuilders.standaloneSetup(
                new PayInController(
                    mock(CreatePayInUseCase.class),
                    new QueryPayInUseCase(store),
                    mock(CreationReplies.class)))
            .setControllerAdvice(new ApiExceptionHandler())
            .setMessageConverters(StrictJson.converters())
            .addFilters(new CorrelationIdFilter())
            .addInterceptors(new DeclaredQueryInterceptor())
            .build();
  }

  @Test
  void mapsCurrentDetailWithRealFirstPagesWithoutPayerData() throws Exception {
    HistoryPage history =
        new HistoryPage(
            PayInHttpFixture.allocated().transitions(), Optional.of(new HistoryPage.Cursor(ID, 2)));
    TransferPage transfers =
        new TransferPage(
            List.of(
                new TransferPage.Item(TRANSFER, PayInHttpFixture.transfer(), NOW.plusSeconds(61))),
            Optional.of(new TransferPage.Cursor(ID, NOW.plusSeconds(61), TRANSFER)));
    when(store.detail(ID))
        .thenReturn(
            new PayInDetails(PayInHttpFixture.allocated().payIn().snapshot(), transfers, history));
    MvcResult result = mvc.perform(get(URL + "/" + ID)).andExpect(status().isOk()).andReturn();
    JsonNode json = new ObjectMapper().readTree(result.getResponse().getContentAsByteArray());
    JsonNode payload = json.get("payload");
    assertThat(json.get("response_code").asText()).isEqualTo("000");
    assertThat(payload.get("order").get("state").asText()).isEqualTo("AWAITING_PAYMENT");
    assertThat(payload.get("order").get("expected_amount").asText()).isEqualTo("100000000");
    assertThat(payload.get("transfers").get("items").get(0).get("block_number").asText())
        .isEqualTo("100");
    assertThat(payload.get("transfers").get("next_cursor").asText())
        .isEqualTo(PayInCursorCodec.encode(transfers.nextCursor().orElseThrow()));
    assertThat(payload.get("state_history").get("items").get(0).get("previous_state").asText())
        .isEqualTo("CREATED");
    assertThat(result.getResponse().getContentAsString())
        .doesNotContain("payer", "TEST-001", "email", "Synthetic Payer");
  }

  @Test
  void mapsDefaultHistoryAndExplicitTransferPageCursors() throws Exception {
    HistoryPage history =
        new HistoryPage(PayInHttpFixture.created().transitions(), Optional.empty());
    when(store.history(ID, 20, Optional.empty())).thenReturn(history);
    MvcResult first =
        mvc.perform(get(URL + "/" + ID + "/state-history")).andExpect(status().isOk()).andReturn();
    assertThat(
            new ObjectMapper()
                .readTree(first.getResponse().getContentAsByteArray())
                .get("payload")
                .get("next_cursor")
                .isNull())
        .isTrue();
    TransferPage.Cursor cursor = new TransferPage.Cursor(ID, NOW, TRANSFER);
    when(store.transfers(ID, 100, Optional.of(cursor)))
        .thenReturn(new TransferPage(List.of(), Optional.empty()));
    mvc.perform(
            get(URL + "/" + ID + "/transfers")
                .param("limit", "100")
                .param("cursor", PayInCursorCodec.encode(cursor)))
        .andExpect(status().isOk());
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "101", "-1", "1.0", "1e1", "9999999999999999", "", " 20", "01"})
  void rejectsInvalidLimitsBeforeStore(String value) throws Exception {
    mvc.perform(get(URL + "/" + ID + "/transfers").param("limit", value))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(store);
  }

  @ParameterizedTest
  @ValueSource(strings = {"garbage", "1-1-1-1-1", "22222222-2222-4222-8222-22222222222x"})
  void rejectsNonCanonicalIdentifiers(String value) throws Exception {
    mvc.perform(get(URL + "/" + value)).andExpect(status().isBadRequest());
    verifyNoInteractions(store);
  }

  @Test
  void rejectsDuplicateAndUnknownQueryParameters() throws Exception {
    mvc.perform(get(URL + "/" + ID + "/transfers").param("limit", "1", "2"))
        .andExpect(status().isBadRequest());
    mvc.perform(get(URL + "/" + ID + "/state-history").param("unknown", "x"))
        .andExpect(status().isBadRequest());
    mvc.perform(get(URL + "/" + ID).param("limit", "20")).andExpect(status().isBadRequest());
    verifyNoInteractions(store);
  }

  @Test
  void rejectsWrongEndpointAndParentCursors() throws Exception {
    String history = PayInCursorCodec.encode(new HistoryPage.Cursor(ID, 1));
    String otherParent =
        PayInCursorCodec.encode(
            new HistoryPage.Cursor(UUID.fromString("33333333-3333-4333-8333-333333333333"), 1));
    mvc.perform(get(URL + "/" + ID + "/transfers").param("cursor", history))
        .andExpect(status().isBadRequest());
    mvc.perform(get(URL + "/" + ID + "/state-history").param("cursor", otherParent))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(store);
  }

  @ParameterizedTest
  @CsvSource({
    "INVALID_REQUEST,400,100",
    "MERCHANT_NOT_FOUND,404,102",
    "UNSUPPORTED_ASSET_NETWORK,422,101",
    "IDEMPOTENCY_CONFLICT,409,103",
    "CLIENT_ORDER_CONFLICT,409,104",
    "PAY_IN_NOT_FOUND,404,106",
    "STORAGE_UNAVAILABLE,503,111"
  })
  void mapsCreationDictionaryWithoutUnsafeFields(
      ApplicationProblem.Kind kind, int expectedStatus, String code) throws Exception {
    when(store.detail(ID))
        .thenThrow(new ApplicationProblem(kind, List.of("cursor", "payer@example.com")));
    MvcResult result =
        mvc.perform(get(URL + "/" + ID).header("X-Correlation-Id", "synthetic-001"))
            .andExpect(status().is(expectedStatus))
            .andReturn();
    JsonNode json = new ObjectMapper().readTree(result.getResponse().getContentAsByteArray());
    assertThat(json.get("response_code").asText()).isEqualTo(code);
    assertThat(json.get("payload").get("correlation_id").asText()).isEqualTo("synthetic-001");
    assertThat(json.get("payload").get("fields").toString()).isEqualTo("[\"cursor\"]");
    assertThat(result.getResponse().getContentAsString()).doesNotContain("payer@example.com");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "unsafe\nvalue",
        "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
        ""
      })
  void replacesUnsafeCorrelationAndHidesInternalMessages(String correlation) throws Exception {
    when(store.detail(ID))
        .thenThrow(new IllegalStateException("private payer@example.com internal database"));
    MvcResult result =
        mvc.perform(get(URL + "/" + ID).header("X-Correlation-Id", correlation))
            .andExpect(status().isInternalServerError())
            .andReturn();
    JsonNode json = new ObjectMapper().readTree(result.getResponse().getContentAsByteArray());
    assertThat(json.get("response_code").asText()).isEqualTo("114");
    assertThat(json.get("payload").get("correlation_id").asText()).matches("[A-Za-z0-9._:-]{1,64}");
    assertThat(result.getResponse().getContentAsString())
        .doesNotContain("private", "payer@example.com", "database");
  }

  @Test
  void mapsDomainValidationWithoutLeakingExceptionMessage() throws Exception {
    when(store.detail(ID)).thenThrow(new DomainRuleViolation("sensitive payer@example.com"));
    MvcResult result =
        mvc.perform(get(URL + "/" + ID)).andExpect(status().isBadRequest()).andReturn();
    assertThat(result.getResponse().getContentAsString())
        .doesNotContain("sensitive", "payer@example.com");
  }

  @Test
  void echoesTheCallerCorrelationIdInHeaderAndErrorBody() throws Exception {
    when(store.detail(ID)).thenThrow(new IllegalStateException("defect"));
    MvcResult result =
        mvc.perform(get(URL + "/" + ID).header("X-Correlation-Id", "checkout-42"))
            .andExpect(status().isInternalServerError())
            .andReturn();
    JsonNode json = new ObjectMapper().readTree(result.getResponse().getContentAsByteArray());
    assertThat(result.getResponse().getHeader("X-Correlation-Id")).isEqualTo("checkout-42");
    assertThat(json.get("payload").get("correlation_id").asText()).isEqualTo("checkout-42");
  }

  @Test
  void generatedCorrelationIdIsTheSameInHeaderAndErrorBody() throws Exception {
    MvcResult result =
        mvc.perform(get(URL + "/not-a-uuid")).andExpect(status().isBadRequest()).andReturn();
    JsonNode json = new ObjectMapper().readTree(result.getResponse().getContentAsByteArray());
    assertThat(result.getResponse().getHeader("X-Correlation-Id"))
        .isEqualTo(json.get("payload").get("correlation_id").asText());
  }

  @Test
  void serverSideIllegalArgumentIsAnInternalErrorNotAClientError() throws Exception {
    when(store.detail(ID)).thenThrow(new IllegalArgumentException("unknown stored state"));
    MvcResult result =
        mvc.perform(get(URL + "/" + ID)).andExpect(status().isInternalServerError()).andReturn();
    assertThat(result.getResponse().getContentAsString())
        .contains("\"response_code\":\"114\"")
        .doesNotContain("unknown stored state");
  }

  @Test
  void unsupportedMethodUsesTheErrorEnvelope() throws Exception {
    MvcResult result =
        mvc.perform(post(URL + "/" + ID)).andExpect(status().isMethodNotAllowed()).andReturn();
    assertThat(result.getResponse().getContentAsString())
        .contains("\"response_code\":\"100\"")
        .contains("\"error\":\"INVALID_REQUEST\"");
    assertThat(result.getResponse().getHeader("X-Correlation-Id")).isNotBlank();
  }
}
