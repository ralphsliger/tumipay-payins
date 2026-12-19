package com.tumipay.usecase.querymerchantbalance;

import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.ledger.MerchantBalance;
import com.tumipay.model.ledger.gateways.JournalQuery;
import com.tumipay.model.merchant.gateways.MerchantDirectory;
import java.util.UUID;

public final class QueryMerchantBalanceUseCase {

  private final MerchantDirectory merchants;
  private final AssetRegistry assets;
  private final JournalQuery journal;

  public QueryMerchantBalanceUseCase(
      MerchantDirectory merchants, AssetRegistry assets, JournalQuery journal) {
    this.merchants = merchants;
    this.assets = assets;
    this.journal = journal;
  }

  public MerchantBalance balance(UUID merchantId, String assetCode) {
    if (!merchants.exists(merchantId)) {
      throw new ApplicationProblem(ApplicationProblem.Kind.MERCHANT_NOT_FOUND);
    }
    int decimals =
        assets
            .maximumDecimals(assetCode)
            .orElseThrow(() -> new ApplicationProblem(ApplicationProblem.Kind.ASSET_NOT_FOUND));
    return MerchantBalance.aggregate(
        merchantId, assetCode, decimals, journal.findLiabilityNets(merchantId, assetCode));
  }
}
