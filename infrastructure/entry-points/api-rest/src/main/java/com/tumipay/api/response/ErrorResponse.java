package com.tumipay.api.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

public record ErrorResponse(
    String error,
    String correlationId,
    @JsonInclude(JsonInclude.Include.NON_NULL) UUID payInId,
    List<String> fields) {}
