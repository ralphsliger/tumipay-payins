package com.tumipay.api.controller;

import com.tumipay.api.response.Envelope;
import com.tumipay.api.response.MerchantBalanceResponse;
import com.tumipay.api.validation.RequestParameters;
import com.tumipay.model.ledger.MerchantBalance;
import com.tumipay.usecase.querymerchantbalance.QueryMerchantBalanceUseCase;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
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
      @PathVariable("asset_code") String assetCode,
      HttpServletRequest request) {
    RequestParameters.query(request, Set.of());
    UUID merchant = RequestParameters.identifier(merchantId, "merchant_id");
    MerchantBalance balance =
        queryMerchantBalanceUseCase.balance(merchant, RequestParameters.assetCode(assetCode));
    return Envelope.success(
        new MerchantBalanceResponse(
            balance.merchantId(),
            balance.assetCode(),
            balance.units().toString(),
            balance.decimals()));
  }
}
