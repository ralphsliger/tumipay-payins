package com.tumipay.persistence.mapper;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.payin.query.TransferPage;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import jakarta.persistence.Tuple;
import java.util.UUID;

public final class TransferRowMapper {

  private TransferRowMapper() {}

  public static TransferPage.Item fromRow(Tuple row) {
    OnChainTransfer transfer =
        OnChainTransfer.restore(
            facts(row),
            row.get("confirmations", Number.class).intValue(),
            PayInEntityMapper.instant(row.get("last_event_at")),
            row.get("reorganized", Boolean.class),
            row.get("conflicting", Boolean.class));
    return new TransferPage.Item(
        row.get("transfer_id", UUID.class),
        transfer,
        PayInEntityMapper.instant(row.get("recorded_at")));
  }

  private static TransferFacts facts(Tuple row) {
    String network = row.get("network_code", String.class);
    return new TransferFacts(
        new TransferIdentity(
            network,
            row.get("transaction_hash", String.class),
            row.get("log_index", Number.class).intValue()),
        deployment(row),
        new ChainAddress(network, row.get("source_address", String.class)),
        new ChainAddress(network, row.get("destination_address", String.class)),
        NumericColumn.minorUnits(row.get("amount")),
        row.get("block_number", Number.class).longValue(),
        PayInEntityMapper.instant(row.get("occurred_at")));
  }

  private static AssetDeployment deployment(Tuple row) {
    return new AssetDeployment(
        row.get("deployment_id", UUID.class),
        row.get("asset_code", String.class),
        row.get("deployment_network_code", String.class),
        row.get("token_identifier", String.class),
        row.get("deployment_version", Number.class).intValue(),
        row.get("decimals", Number.class).intValue(),
        NumericColumn.minorUnits(row.get("max_amount")));
  }
}
