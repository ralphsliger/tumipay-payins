package com.tumipay.api.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OpenApiController {

  private final Resource contract;

  public OpenApiController(@Value("classpath:openapi.yaml") Resource contract) {
    this.contract = contract;
  }

  @GetMapping(value = "/openapi.yaml", produces = "application/yaml")
  public Resource getContract() {
    return contract;
  }
}
