package com.tumipay.persistence.adapter;

import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.ledger.BalanceByPrecision;
import com.tumipay.model.ledger.gateways.JournalQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class JpaJournalQuery implements JournalQuery {

  private final EntityManager entityManager;

  public JpaJournalQuery(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @Override
  public List<BalanceByPrecision> findLiabilityNets(UUID merchantId, String assetCode) {
    List<Object[]> rows;
    try {
      rows =
          entityManager
              .createNativeQuery(
                  """
                  SELECT d.decimals,
                      sum(CASE p.side WHEN 'CREDIT' THEN p.amount ELSE -p.amount END)
                  FROM ledger_posting p
                  JOIN ledger_account a ON a.id = p.account_id
                  JOIN asset_network d ON d.id = a.deployment_id
                  WHERE a.account_type = 'MERCHANT_LIABILITY' AND a.merchant_id = :merchant
                      AND d.asset_code = :asset
                  GROUP BY d.decimals
                  ORDER BY d.decimals
                  """,
                  Object[].class)
              .setParameter("merchant", merchantId)
              .setParameter("asset", assetCode)
              .getResultList();
    } catch (PersistenceException exception) {
      throw new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
    }
    List<BalanceByPrecision> balances = new ArrayList<>();
    for (Object[] row : rows) {
      balances.add(
          new BalanceByPrecision(
              merchantId,
              assetCode,
              ((Number) row[0]).intValue(),
              ((BigDecimal) row[1]).toBigIntegerExact()));
    }
    return balances;
  }
}
