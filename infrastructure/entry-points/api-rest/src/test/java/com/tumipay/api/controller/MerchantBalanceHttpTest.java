package com.tumipay.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tumipay.api.exception.ApiExceptionHandler;
import com.tumipay.api.fixture.StrictJson;
import com.tumipay.api.validation.DeclaredQueryInterceptor;
import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.ledger.BalanceByPrecision;
import com.tumipay.model.ledger.gateways.JournalQuery;
import com.tumipay.model.merchant.gateways.MerchantDirectory;
import com.tumipay.usecase.querymerchantbalance.QueryMerchantBalanceUseCase;
import java.math.BigInteger;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class MerchantBalanceHttpTest {

  private static final UUID MERCHANT = UUID.fromString("11111111-1111-4111-8111-111111111111");
  private static final String URL = "/api/v1/merchants/" + MERCHANT + "/balances/";

  private final MerchantDirectory merchants = mock(MerchantDirectory.class);
  private final AssetRegistry assets = mock(AssetRegistry.class);
  private final JournalQuery journal = mock(JournalQuery.class);
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    mvc =
        MockMvcBuilders.standaloneSetup(
                new MerchantBalanceController(
                    new QueryMerchantBalanceUseCase(merchants, assets, journal)))
            .setControllerAdvice(new ApiExceptionHandler())
            .setMessageConverters(StrictJson.converters())
            .addInterceptors(new DeclaredQueryInterceptor())
            .build();
  }

  @Test
  void returnsTheExactLedgerDerivedBalanceAsADecimalString() throws Exception {
    when(merchants.exists(MERCHANT)).thenReturn(true);
    when(assets.maximumDecimals("USDC")).thenReturn(OptionalInt.of(6));
    when(journal.findLiabilityNets(MERCHANT, "USDC"))
        .thenReturn(
            List.of(
                new BalanceByPrecision(
                    MERCHANT, "USDC", 6, new BigInteger("123456789012345678901234567890"))));

    JsonNode json = read(mvc.perform(get(URL + "USDC")).andExpect(status().isOk()).andReturn());

    assertThat(json.get("response_code").asText()).isEqualTo("000");
    assertThat(json.get("payload").toString())
        .isEqualTo(
            "{\"merchant_id\":\""
                + MERCHANT
                + "\",\"asset_code\":\"USDC\",\"balance\":\"123456789012345678901234567890\",\"decimals\":6}");
  }

  @ParameterizedTest
  @CsvSource({
    "/api/v1/merchants/not-a-uuid/balances/USDC, merchant_id",
    "/api/v1/merchants/11111111-1111-4111-8111-111111111111/balances/usdc, asset_code",
    "/api/v1/merchants/11111111-1111-4111-8111-111111111111/balances/USDC?limit=1, query"
  })
  void rejectsMalformedRequestsBeforeReadingAnything(String path, String field) throws Exception {
    JsonNode json = read(mvc.perform(get(path)).andExpect(status().isBadRequest()).andReturn());

    assertThat(json.get("response_code").asText()).isEqualTo("100");
    assertThat(json.get("payload").get("fields").get(0).asText()).isEqualTo(field);
    verifyNoInteractions(merchants, assets, journal);
  }

  @Test
  void unknownMerchantIsNotFound() throws Exception {
    when(merchants.exists(MERCHANT)).thenReturn(false);

    JsonNode json =
        read(mvc.perform(get(URL + "USDC")).andExpect(status().isNotFound()).andReturn());

    assertThat(json.get("response_code").asText()).isEqualTo("102");
  }

  @Test
  void unregisteredAssetIsNotFound() throws Exception {
    when(merchants.exists(MERCHANT)).thenReturn(true);
    when(assets.maximumDecimals("DAI")).thenReturn(OptionalInt.empty());

    JsonNode json =
        read(mvc.perform(get(URL + "DAI")).andExpect(status().isNotFound()).andReturn());

    assertThat(json.get("response_code").asText()).isEqualTo("112");
    assertThat(json.get("payload").get("error").asText()).isEqualTo("RESOURCE_NOT_FOUND");
  }

  @Test
  void inconsistentLedgerProjectionIsAnInternalErrorWithoutDetail() throws Exception {
    when(merchants.exists(MERCHANT)).thenReturn(true);
    when(assets.maximumDecimals("USDC")).thenReturn(OptionalInt.of(6));
    when(journal.findLiabilityNets(MERCHANT, "USDC"))
        .thenReturn(
            List.of(
                new BalanceByPrecision(MERCHANT, "USDC", 6, BigInteger.ONE),
                new BalanceByPrecision(MERCHANT, "USDC", 6, BigInteger.ONE)));

    MvcResult result =
        mvc.perform(get(URL + "USDC")).andExpect(status().isInternalServerError()).andReturn();

    assertThat(read(result).get("response_code").asText()).isEqualTo("114");
    assertThat(result.getResponse().getContentAsString()).doesNotContain("precision", "Balance");
  }

  @Test
  void storageFailureIsUnavailable() throws Exception {
    when(merchants.exists(MERCHANT))
        .thenThrow(new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE));

    JsonNode json =
        read(mvc.perform(get(URL + "USDC")).andExpect(status().isServiceUnavailable()).andReturn());

    assertThat(json.get("response_code").asText()).isEqualTo("111");
  }

  private static JsonNode read(MvcResult result) throws Exception {
    return new ObjectMapper().readTree(result.getResponse().getContentAsByteArray());
  }
}
