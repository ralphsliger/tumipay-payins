package com.tumipay.api.response;

import java.util.List;
import java.util.UUID;

public record PayInResponse(
    UUID payInId,
    UUID merchantId,
    String clientOrderId,
    String state,
    List<String> reasons,
    String depositAddress,
    String networkCode,
    String assetCode,
    String expectedAmount,
    int decimals,
    int requiredConfirmations,
    String createdAt,
    String expiresAt,
    String paymentInstructions) {}
