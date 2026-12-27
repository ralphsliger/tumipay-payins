package com.tumipay.persistence.repository;

import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.persistence.entity.PayInEntity;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class PayInRepository {

  private final EntityManager entityManager;
  private final AssetRegistry assets;
  private final JournalRepository journals;

  public PayInRepository(EntityManager entityManager, AssetRegistry assets) {
    this.entityManager = entityManager;
    this.assets = assets;
    this.journals = new JournalRepository(entityManager, assets);
  }

  public PayInEntity lock(UUID payInId) {
    entityManager.createNativeQuery("SET LOCAL lock_timeout = '2s'").executeUpdate();
    PayInEntity entity =
        entityManager.find(PayInEntity.class, payInId, LockModeType.PESSIMISTIC_WRITE);
    if (entity == null) {
      throw new ApplicationProblem(ApplicationProblem.Kind.PAY_IN_NOT_FOUND);
    }
    return entity;
  }

  public boolean exists(UUID payInId) {
    return (boolean)
        entityManager
            .createNativeQuery("SELECT EXISTS(SELECT 1 FROM pay_in WHERE id = :id)")
            .setParameter("id", payInId)
            .getSingleResult();
  }

  public Optional<PayInSnapshot> findSnapshot(UUID payInId) {
    return Optional.ofNullable(entityManager.find(PayInEntity.class, payInId)).map(this::snapshot);
  }

  private PayInSnapshot snapshot(PayInEntity entity) {
    return PayInEntityMapper.snapshot(
        entity,
        assets.findDeployment(entity.deploymentId()).orElseThrow(),
        depositAddress(entity.id()));
  }

  public PayIn restore(PayInEntity entity) {
    return PayIn.restore(
        snapshot(entity), settlement(entity), entity.reversalEntryId().flatMap(journals::find));
  }

  public Optional<JournalEntry> settlement(PayInEntity entity) {
    return entity.settlementEntryId().flatMap(journals::find);
  }

  public Optional<DepositAddress> depositAddress(UUID payInId) {
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT provider_code, network_code, address FROM deposit_address
                WHERE pay_in_id = :id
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

  public List<UUID> findExpiredUnpaid(Instant now, int limit) {
    return entityManager
        .createNativeQuery(
            """
            SELECT id FROM pay_in WHERE state IN ('CREATED', 'AWAITING_PAYMENT')
            AND expires_at <= :now ORDER BY expires_at, id LIMIT :limit
            """,
            UUID.class)
        .setParameter("now", now)
        .setParameter("limit", limit)
        .getResultList();
  }
}
