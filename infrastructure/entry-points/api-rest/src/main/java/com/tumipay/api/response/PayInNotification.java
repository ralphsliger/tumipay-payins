package com.tumipay.api.response;

import java.util.List;
import java.util.UUID;

public record PayInNotification(
    UUID notificationId,
    UUID payInId,
    long sequence,
    String state,
    List<String> reasons,
    String occurredAt,
    String assetCode,
    String expectedAmount,
    int decimals,
    String financialEffect) {}
