package com.tumipay.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tumipay.api.filter.SecurityHeadersFilter;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class OpenApiControllerTest {

  @Test
  void shouldServeThePackagedCanonicalContractWithSecurityHeaders() throws Exception {
    ClassPathResource contract = new ClassPathResource("openapi.yaml");
    MockMvc mockMvc =
        MockMvcBuilders.standaloneSetup(new OpenApiController(contract))
            .addFilters(new SecurityHeadersFilter())
            .build();

    MvcResult result =
        mockMvc
            .perform(get("/openapi.yaml"))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/yaml"))
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(header().string("Cache-Control", "no-store"))
            .andReturn();

    assertThat(result.getResponse().getContentAsByteArray())
        .isEqualTo(contract.getContentAsByteArray());
  }
}
