package com.tumipay.api.controller;

import com.tumipay.api.mapper.MerchantBalanceResponseMapper;
import com.tumipay.api.response.Envelope;
import com.tumipay.api.response.MerchantBalanceResponse;
import com.tumipay.api.validation.RequestParameters;
import com.tumipay.usecase.querymerchantbalance.QueryMerchantBalanceUseCase;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public final class MerchantBalanceController {

  private final QueryMerchantBalanceUseCase queryMerchantBalanceUseCase;

  @GetMapping("/api/v1/merchants/{merchant_id}/balances/{asset_code}")
  public Envelope<MerchantBalanceResponse> balance(
      @PathVariable("merchant_id") String merchantId,
      @PathVariable("asset_code") String assetCode) {
    UUID merchant = RequestParameters.identifier(merchantId, "merchant_id");
    String asset = RequestParameters.assetCode(assetCode);
    return MerchantBalanceResponseMapper.balance(
        queryMerchantBalanceUseCase.balance(merchant, asset));
  }
}
