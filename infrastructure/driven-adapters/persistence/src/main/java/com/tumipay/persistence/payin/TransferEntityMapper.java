package com.tumipay.persistence.payin;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.query.TransferPage;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.registry.AssetDeploymentMapper;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.UUID;

public final class TransferEntityMapper {

  private static final int DEPLOYMENT_COLUMN_OFFSET = 14;

  private TransferEntityMapper() {}

  public static TransferPage.Item fromRow(Object[] row) {
    AssetDeployment deployment =
        AssetDeploymentMapper.fromRow(
            Arrays.copyOfRange(row, DEPLOYMENT_COLUMN_OFFSET, row.length));
    String network = (String) row[1];
    TransferFacts facts =
        new TransferFacts(
            new TransferIdentity(network, (String) row[2], ((Number) row[3]).intValue()),
            deployment,
            new ChainAddress(network, (String) row[4]),
            new ChainAddress(network, (String) row[5]),
            new MinorUnits(((BigDecimal) row[6]).toBigIntegerExact()),
            ((Number) row[7]).longValue(),
            PayInEntityMapper.instant(row[9]));
    OnChainTransfer transfer =
        OnChainTransfer.restore(
            facts,
            ((Number) row[8]).intValue(),
            PayInEntityMapper.instant(row[10]),
            (boolean) row[12],
            (boolean) row[13]);
    return new TransferPage.Item((UUID) row[0], transfer, PayInEntityMapper.instant(row[11]));
  }
}
