package com.tumipay.persistence.repository;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.custodyevent.EventDisposition;
import com.tumipay.model.custodyevent.EventLease;
import com.tumipay.model.custodyevent.TransferGuard;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.exception.EventLeaseLost;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import com.tumipay.persistence.projection.CustodyObservation;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class CustodyObservationRepository {

  private final EntityManager entityManager;

  public CustodyObservationRepository(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  public CustodyObservation read(UUID receiptId) {
    Object[] row =
        (Object[])
            entityManager
                .createNativeQuery(
                    """
                    SELECT event_id, event_type, network_code, transaction_hash, log_index,
                        source_address, destination_address, asset_code, token_contract, amount,
                        block_number, confirmations, occurred_at, event_at, deployment_id,
                        routing_address
                    FROM custody_event WHERE id = :id
                    """,
                    Object[].class)
                .setParameter("id", receiptId)
                .getSingleResult();
    String network = (String) row[2];
    CustodyEvent event =
        new CustodyEvent(
            (String) row[0],
            CustodyEventType.valueOf((String) row[1]),
            TransferIdentity.evm(network, (String) row[3], ((Number) row[4]).intValue()),
            ChainAddress.evm(network, (String) row[5]),
            ChainAddress.evm(network, (String) row[6]),
            Optional.ofNullable((String) row[7]),
            Optional.ofNullable((String) row[8]).map(token -> ChainAddress.evm(network, token)),
            new MinorUnits(integer(row[9])),
            ((Number) row[10]).longValue(),
            ((Number) row[11]).intValue(),
            PayInEntityMapper.instant(row[12]),
            PayInEntityMapper.instant(row[13]));
    return new CustodyObservation(
        receiptId,
        event,
        Optional.ofNullable((UUID) row[14]),
        Optional.ofNullable((String) row[15]));
  }

  public static TransferGuard guard(
      TransferIdentity identity, Object[] row, Optional<AssetDeployment> deployment) {
    Optional<TransferFacts> facts =
        deployment.map(
            resolved ->
                new TransferFacts(
                    identity,
                    resolved,
                    ChainAddress.evm(identity.networkCode(), (String) row[3]),
                    ChainAddress.evm(identity.networkCode(), (String) row[0]),
                    new MinorUnits(integer(row[4])),
                    ((Number) row[5]).longValue(),
                    PayInEntityMapper.instant(row[6])));
    return new TransferGuard(identity, facts, (Boolean) row[7], (Boolean) row[8]);
  }

  public boolean otherUnresolved(UUID receiptId, String networkCode, String routingAddress) {
    return !entityManager
        .createNativeQuery(
            """
            SELECT 1 FROM custody_event
            WHERE network_code = :network AND routing_address = :routing AND id <> :receipt
              AND (status IN ('PENDING', 'EXHAUSTED')
                   OR (status = 'QUARANTINED' AND disposition = 'UNKNOWN_ADDRESS'))
            LIMIT 1
            """)
        .setParameter("network", networkCode)
        .setParameter("routing", routingAddress)
        .setParameter("receipt", receiptId)
        .getResultList()
        .isEmpty();
  }

  public void requireLease(EventLease lease) {
    List<?> current =
        entityManager
            .createNativeQuery(
                """
                SELECT id FROM custody_event
                WHERE id = :id AND lease_token = :token AND status = 'PENDING' FOR UPDATE
                """)
            .setParameter("id", lease.receiptId())
            .setParameter("token", lease.token())
            .getResultList();
    if (current.isEmpty()) {
      throw new EventLeaseLost();
    }
  }

  public Optional<OnChainTransfer> projection(
      TransferIdentity identity, Optional<TransferGuard> guard) {
    Optional<TransferFacts> facts = guard.flatMap(TransferGuard::originalFacts);
    if (facts.isEmpty()) {
      return Optional.empty();
    }
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT confirmations, last_event_at, reorganized, conflicting FROM transfer
                WHERE network_code = :network AND transaction_hash = :hash AND log_index = :logIndex
                """,
                Object[].class)
            .setParameter("network", identity.networkCode())
            .setParameter("hash", identity.transactionHash())
            .setParameter("logIndex", identity.logIndex())
            .getResultList();
    return rows.stream()
        .findFirst()
        .map(
            row ->
                OnChainTransfer.restore(
                    facts.get(),
                    ((Number) row[0]).intValue(),
                    PayInEntityMapper.instant(row[1]),
                    (Boolean) row[2],
                    (Boolean) row[3]));
  }

  public void save(UUID payInId, OnChainTransfer transfer, Instant now) {
    TransferFacts facts = transfer.facts();
    entityManager
        .createNativeQuery(
            """
            INSERT INTO transfer(id, pay_in_id, deployment_id, network_code, transaction_hash,
                log_index, source_address, destination_address, amount, block_number, confirmations,
                occurred_at, last_event_at, recorded_at, reorganized, conflicting)
            VALUES (:id, :payIn, :deployment, :network, :hash, :logIndex, :source, :destination,
                :amount, :block, :confirmations, :occurred, :lastEvent, :now, :reorganized,
                :conflicting)
            ON CONFLICT (network_code, transaction_hash, log_index) DO UPDATE
            SET confirmations = EXCLUDED.confirmations, last_event_at = EXCLUDED.last_event_at,
                reorganized = EXCLUDED.reorganized, conflicting = EXCLUDED.conflicting
            """)
        .setParameter("id", UUID.randomUUID())
        .setParameter("payIn", payInId)
        .setParameter("deployment", facts.deployment().id())
        .setParameter("network", facts.identity().networkCode())
        .setParameter("hash", facts.identity().transactionHash())
        .setParameter("logIndex", facts.identity().logIndex())
        .setParameter("source", facts.source().value())
        .setParameter("destination", facts.destination().value())
        .setParameter("amount", facts.amount().value())
        .setParameter("block", facts.blockNumber())
        .setParameter("confirmations", transfer.confirmations())
        .setParameter("occurred", facts.occurredAt())
        .setParameter("lastEvent", transfer.lastEventAt())
        .setParameter("now", now)
        .setParameter("reorganized", transfer.isReorganized())
        .setParameter("conflicting", transfer.hasConflictingFacts())
        .executeUpdate();
  }

  public void complete(
      EventLease lease, EventDisposition disposition, Instant now, Instant retryAt) {
    entityManager
        .createNativeQuery(
            """
            UPDATE custody_event
            SET status = :status, disposition = :disposition, lease_token = NULL,
                leased_until = NULL, last_failure = NULL, next_attempt_at = :next,
                processed_at = CASE WHEN :status = 'PENDING' THEN NULL ELSE CAST(:now AS TIMESTAMPTZ) END
            WHERE id = :id AND lease_token = :token
            """)
        .setParameter("status", statusOf(disposition))
        .setParameter("disposition", disposition.name())
        .setParameter("next", disposition.retriesLater() ? retryAt : now)
        .setParameter("now", now)
        .setParameter("id", lease.receiptId())
        .setParameter("token", lease.token())
        .executeUpdate();
  }

  private static String statusOf(EventDisposition disposition) {
    return switch (disposition) {
      case APPLIED -> "PROCESSED";
      case AWAITING_ADDRESS -> "PENDING";
      case UNKNOWN_ADDRESS, INVALID_DEPLOYMENT -> "QUARANTINED";
    };
  }

  private static BigInteger integer(Object value) {
    return value instanceof BigDecimal decimal ? decimal.toBigIntegerExact() : (BigInteger) value;
  }
}
