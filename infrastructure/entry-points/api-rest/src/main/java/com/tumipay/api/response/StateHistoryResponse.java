package com.tumipay.api.response;

import java.util.List;

public record StateHistoryResponse(
    long sequence,
    String previousState,
    String state,
    List<String> reasons,
    String changedAt,
    String financialEffect) {}
