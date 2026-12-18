package com.tumipay.model.creation;

import com.tumipay.model.payin.PayInChange;

public record NewPayIn(
    CreationDetails details,
    String idempotencyKey,
    String fingerprint,
    int normalizationVersion,
    int expirationMinutes,
    PayInChange creation) {}
