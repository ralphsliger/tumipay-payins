package com.tumipay.api.mapper;

import com.tumipay.api.response.Envelope;
import com.tumipay.api.response.MerchantBalanceResponse;
import com.tumipay.model.ledger.MerchantBalance;

public final class MerchantBalanceResponseMapper {

  private MerchantBalanceResponseMapper() {}

  public static Envelope<MerchantBalanceResponse> balance(MerchantBalance balance) {
    return Envelope.success(
        new MerchantBalanceResponse(
            balance.merchantId(),
            balance.assetCode(),
            balance.units().toString(),
            balance.decimals()));
  }
}
