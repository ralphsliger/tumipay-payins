package com.tumipay.api.balance;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.tumipay.api.payin.PayInApiMapper;
import com.tumipay.api.payin.PayInRequestValues;
import com.tumipay.model.creation.CreationProblem;
import com.tumipay.model.ledger.MerchantBalance;
import com.tumipay.usecase.querymerchantbalance.QueryMerchantBalanceUseCase;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class MerchantBalanceController {

  private final QueryMerchantBalanceUseCase balances;

  public MerchantBalanceController(QueryMerchantBalanceUseCase balances) {
    this.balances = balances;
  }

  @GetMapping("/api/v1/merchants/{merchant_id}/balances/{asset_code}")
  public PayInApiMapper.Envelope<Balance> balance(
      @PathVariable("merchant_id") String merchantId,
      @PathVariable("asset_code") String assetCode,
      HttpServletRequest request) {
    PayInRequestValues.query(request, Set.of());
    UUID merchant = PayInRequestValues.identifier(merchantId, "merchant_id");
    if (!assetCode.matches("[A-Z][A-Z0-9]{0,15}")) {
      throw CreationProblem.invalid("asset_code");
    }
    MerchantBalance balance = balances.balance(merchant, assetCode);
    return new PayInApiMapper.Envelope<>(
        "000",
        "Successful operation",
        new Balance(
            balance.merchantId(),
            balance.assetCode(),
            balance.units().toString(),
            balance.decimals()));
  }

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Balance(UUID merchantId, String assetCode, String balance, int decimals) {}
}
