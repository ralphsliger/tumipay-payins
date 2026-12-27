package com.tumipay.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.tumipay.api.controller.CustodyEventController;
import com.tumipay.api.controller.MerchantBalanceController;
import com.tumipay.api.controller.OpenApiController;
import com.tumipay.api.controller.PayInController;
import com.tumipay.api.response.CreationReplies;
import com.tumipay.api.validation.DeclaredQueryInterceptor;
import com.tumipay.usecase.createpayin.CreatePayInUseCase;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import com.tumipay.usecase.querymerchantbalance.QueryMerchantBalanceUseCase;
import com.tumipay.usecase.querypayin.QueryPayInUseCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

class QueryValidationConfigurationTest {

  private final GenericWebApplicationContext context =
      new GenericWebApplicationContext(new MockServletContext());

  @BeforeEach
  void startWebConfiguration() {
    AnnotatedBeanDefinitionReader definitions = new AnnotatedBeanDefinitionReader(context);
    definitions.register(
        WebConfiguration.class, QueryValidationConfiguration.class, OpenApiController.class);
    context.registerBean(
        PayInController.class,
        () ->
            new PayInController(
                mock(CreatePayInUseCase.class),
                mock(QueryPayInUseCase.class),
                mock(CreationReplies.class)));
    context.registerBean(
        MerchantBalanceController.class,
        () -> new MerchantBalanceController(mock(QueryMerchantBalanceUseCase.class)));
    context.registerBean(
        CustodyEventController.class,
        () -> new CustodyEventController(mock(IngestCustodyEventUseCase.class)));
    context.refresh();
  }

  @AfterEach
  void closeWebConfiguration() {
    context.close();
  }

  @ParameterizedTest
  @CsvSource({
    "POST, /api/v1/pay-ins, true",
    "GET, /api/v1/pay-ins/order, true",
    "GET, /api/v1/pay-ins/order/state-history, true",
    "GET, /api/v1/pay-ins/order/transfers, true",
    "GET, /api/v1/merchants/merchant/balances/USDC, true",
    "POST, /api/v1/custody/events, false",
    "GET, /openapi.yaml, false"
  })
  void validatesTheQueryOnlyOnMerchantFacingEndpoints(String method, String path, boolean validated)
      throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest(method, path);
    request.setContentType("application/json");
    ServletRequestPathUtils.parseAndCache(request);

    HandlerExecutionChain chain =
        context
            .getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class)
            .getHandler(request);

    assertThat(chain).isNotNull();
    assertThat(
            chain.getInterceptorList().stream()
                .anyMatch(DeclaredQueryInterceptor.class::isInstance))
        .isEqualTo(validated);
  }

  @EnableWebMvc
  static class WebConfiguration {}
}
