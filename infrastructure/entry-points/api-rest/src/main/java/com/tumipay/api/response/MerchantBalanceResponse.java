package com.tumipay.api.response;

import java.util.UUID;

public record MerchantBalanceResponse(
    UUID merchantId, String assetCode, String balance, int decimals) {}
