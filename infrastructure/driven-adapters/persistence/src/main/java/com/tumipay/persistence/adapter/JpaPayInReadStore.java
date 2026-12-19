package com.tumipay.persistence.adapter;

import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.FinancialEffect;
import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.PayInTransition;
import com.tumipay.model.payin.TransitionReason;
import com.tumipay.model.payin.gateways.PayInReadStore;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.PayInDetails;
import com.tumipay.model.payin.query.TransferPage;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.persistence.entity.PayInEntity;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import com.tumipay.persistence.mapper.TransferRowMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Query;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

public final class JpaPayInReadStore implements PayInReadStore {

  private final EntityManager entityManager;
  private final AssetRegistry assets;
  private final TransactionTemplate snapshotRead;

  public JpaPayInReadStore(
      EntityManager entityManager, AssetRegistry assets, PlatformTransactionManager transactions) {
    this.entityManager = entityManager;
    this.assets = assets;
    this.snapshotRead = new TransactionTemplate(transactions);
    this.snapshotRead.setReadOnly(true);
    this.snapshotRead.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.snapshotRead.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    this.snapshotRead.setTimeout(5);
  }

  @Override
  public PayInDetails detail(UUID payInId) {
    try {
      return snapshotRead.execute(
          status -> {
            PayInEntity entity = entityManager.find(PayInEntity.class, payInId);
            if (entity == null) {
              throw missing();
            }
            PayInSnapshot order =
                PayInEntityMapper.snapshot(
                    entity,
                    assets.findDeployment(entity.deploymentId()).orElseThrow(),
                    address(payInId));
            return new PayInDetails(
                order,
                transferPage(payInId, 20, Optional.empty()),
                historyPage(payInId, 20, Optional.empty()));
          });
    } catch (PersistenceException | TransactionException exception) {
      throw new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
    }
  }

  @Override
  public HistoryPage history(UUID payInId, int limit, Optional<HistoryPage.Cursor> cursor) {
    requireLimit(limit);
    try {
      return snapshotRead.execute(
          status -> {
            requireParent(payInId);
            return historyPage(payInId, limit, cursor);
          });
    } catch (PersistenceException | TransactionException exception) {
      throw new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
    }
  }

  private HistoryPage historyPage(UUID payInId, int limit, Optional<HistoryPage.Cursor> cursor) {
    if (cursor.isPresent() && !cursor.get().payInId().equals(payInId)) {
      throw ApplicationProblem.invalid("cursor");
    }
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
            SELECT sequence, previous_state, state, reason, changed_at, financial_effect, hold_reasons
            FROM state_history WHERE pay_in_id = :id AND sequence > :sequence
            ORDER BY sequence LIMIT :limit
            """,
                Object[].class)
            .setParameter("id", payInId)
            .setParameter("sequence", cursor.map(HistoryPage.Cursor::sequence).orElse(0L))
            .setParameter("limit", limit + 1)
            .getResultList();
    List<PayInTransition> items =
        rows.stream().limit(limit).map(JpaPayInReadStore::historyEntry).toList();
    Optional<HistoryPage.Cursor> next =
        rows.size() > limit
            ? Optional.of(new HistoryPage.Cursor(payInId, items.getLast().sequence()))
            : Optional.empty();
    return new HistoryPage(items, next);
  }

  private static PayInTransition historyEntry(Object[] row) {
    return new PayInTransition(
        ((Number) row[0]).longValue(),
        Optional.ofNullable((String) row[1]).map(PayInState::valueOf),
        PayInState.valueOf((String) row[2]),
        PayInEntityMapper.holdReasons((String) row[6]),
        TransitionReason.valueOf((String) row[3]),
        PayInEntityMapper.instant(row[4]),
        FinancialEffect.valueOf((String) row[5]));
  }

  @Override
  public TransferPage transfers(UUID payInId, int limit, Optional<TransferPage.Cursor> cursor) {
    requireLimit(limit);
    try {
      return snapshotRead.execute(
          status -> {
            requireParent(payInId);
            return transferPage(payInId, limit, cursor);
          });
    } catch (PersistenceException | TransactionException exception) {
      throw new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
    }
  }

  private TransferPage transferPage(UUID payInId, int limit, Optional<TransferPage.Cursor> cursor) {
    if (cursor.isPresent() && !cursor.get().payInId().equals(payInId)) {
      throw ApplicationProblem.invalid("cursor");
    }
    String position = cursor.isPresent() ? "AND (t.recorded_at, t.id) > (:at, :transferId) " : "";
    Query query =
        entityManager
            .createNativeQuery(
                """
            SELECT t.id, t.network_code, t.transaction_hash, t.log_index,
                t.source_address, t.destination_address, t.amount, t.block_number, t.confirmations,
                t.occurred_at, t.last_event_at, t.recorded_at, t.reorganized, t.conflicting,
                a.id, a.asset_code, a.network_code, a.token_identifier, a.deployment_version,
                a.decimals, a.max_amount
            FROM transfer t JOIN asset_network a ON a.id = t.deployment_id
            WHERE t.pay_in_id = :id
            """
                    + position
                    + "ORDER BY t.recorded_at, t.id LIMIT :limit",
                Object[].class)
            .setParameter("id", payInId)
            .setParameter("limit", limit + 1);
    cursor.ifPresent(
        value ->
            query
                .setParameter("at", value.recordedAt())
                .setParameter("transferId", value.transferId()));
    List<Object[]> rows = query.getResultList();
    List<TransferPage.Item> items =
        rows.stream().limit(limit).map(TransferRowMapper::fromRow).toList();
    Optional<TransferPage.Cursor> next =
        rows.size() > limit
            ? Optional.of(
                new TransferPage.Cursor(
                    payInId, items.getLast().recordedAt(), items.getLast().transferId()))
            : Optional.empty();
    return new TransferPage(items, next);
  }

  private Optional<DepositAddress> address(UUID payInId) {
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
            SELECT provider_code, network_code, address FROM deposit_address WHERE pay_in_id = :id
            """,
                Object[].class)
            .setParameter("id", payInId)
            .getResultList();
    return rows.stream()
        .findFirst()
        .map(
            row ->
                new DepositAddress(
                    payInId, (String) row[0], new ChainAddress((String) row[1], (String) row[2])));
  }

  private void requireParent(UUID payInId) {
    boolean exists =
        (boolean)
            entityManager
                .createNativeQuery("SELECT EXISTS(SELECT 1 FROM pay_in WHERE id = :id)")
                .setParameter("id", payInId)
                .getSingleResult();
    if (!exists) {
      throw missing();
    }
  }

  private static void requireLimit(int limit) {
    if (limit < 1 || limit > 100) {
      throw ApplicationProblem.invalid("limit");
    }
  }

  private static ApplicationProblem missing() {
    return new ApplicationProblem(ApplicationProblem.Kind.PAY_IN_NOT_FOUND);
  }
}
