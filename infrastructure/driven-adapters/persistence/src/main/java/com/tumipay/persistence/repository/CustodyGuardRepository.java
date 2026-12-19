package com.tumipay.persistence.repository;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.ReceivedCustodyEvent;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.mapper.TransferFactsFingerprint;
import jakarta.persistence.EntityManager;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class CustodyGuardRepository {

  private final EntityManager entityManager;

  public CustodyGuardRepository(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  public boolean isRegisteredNetwork(String networkCode) {
    return !entityManager
        .createNativeQuery("SELECT code FROM network WHERE code = :network")
        .setParameter("network", networkCode)
        .getResultList()
        .isEmpty();
  }

  public ChainAddress registerObservation(ReceivedCustodyEvent received) {
    CustodyEvent event = received.event();
    byte[] fingerprint = TransferFactsFingerprint.transferFacts(event, received.deployment());
    limitLockWait();
    entityManager
        .createNativeQuery(
            """
            INSERT INTO transfer_guard(network_code, transaction_hash, log_index, deployment_id,
                source_address, destination_address, amount, block_number, occurred_at,
                facts_sha256, created_at)
            VALUES (:network, :hash, :logIndex, :deployment, :source, :destination, :amount,
                :block, :occurred, :fingerprint, :created)
            ON CONFLICT (network_code, transaction_hash, log_index) DO NOTHING
            """)
        .setParameter("network", event.identity().networkCode())
        .setParameter("hash", event.identity().transactionHash())
        .setParameter("logIndex", event.identity().logIndex())
        .setParameter("deployment", received.deployment().map(AssetDeployment::id).orElse(null))
        .setParameter("source", event.source().value())
        .setParameter("destination", event.destination().value())
        .setParameter("amount", event.amount().value())
        .setParameter("block", event.blockNumber())
        .setParameter("occurred", event.occurredAt())
        .setParameter("fingerprint", fingerprint)
        .setParameter("created", received.receivedAt())
        .executeUpdate();
    Object[] original = lockTransfer(event.identity());
    boolean conflicting = !Arrays.equals((byte[]) original[1], fingerprint);
    entityManager
        .createNativeQuery(
            """
            UPDATE transfer_guard
            SET conflicting = conflicting OR :conflicting,
                reorganized = reorganized OR :reorganized
            WHERE network_code = :network AND transaction_hash = :hash AND log_index = :logIndex
            """)
        .setParameter("conflicting", conflicting)
        .setParameter("reorganized", event.isReorganization() && !conflicting)
        .setParameter("network", event.identity().networkCode())
        .setParameter("hash", event.identity().transactionHash())
        .setParameter("logIndex", event.identity().logIndex())
        .executeUpdate();
    return new ChainAddress(event.identity().networkCode(), (String) original[0]);
  }

  public void markConflicting(TransferIdentity identity) {
    lockTransfer(identity);
    entityManager
        .createNativeQuery(
            """
            UPDATE transfer_guard SET conflicting = TRUE
            WHERE network_code = :network AND transaction_hash = :hash AND log_index = :logIndex
            """)
        .setParameter("network", identity.networkCode())
        .setParameter("hash", identity.transactionHash())
        .setParameter("logIndex", identity.logIndex())
        .executeUpdate();
  }

  public Object[] lockTransfer(TransferIdentity identity) {
    limitLockWait();
    return (Object[])
        entityManager
            .createNativeQuery(
                """
                SELECT destination_address, facts_sha256, deployment_id, source_address, amount,
                    block_number, occurred_at, reorganized, conflicting
                FROM transfer_guard
                WHERE network_code = :network AND transaction_hash = :hash AND log_index = :logIndex
                FOR UPDATE
                """,
                Object[].class)
            .setParameter("network", identity.networkCode())
            .setParameter("hash", identity.transactionHash())
            .setParameter("logIndex", identity.logIndex())
            .getSingleResult();
  }

  public Optional<UUID> lockAddress(ChainAddress address) {
    limitLockWait();
    entityManager
        .createNativeQuery(
            """
            INSERT INTO address_guard(network_code, address) VALUES (:network, :address)
            ON CONFLICT (network_code, address) DO NOTHING
            """)
        .setParameter("network", address.networkCode())
        .setParameter("address", address.value())
        .executeUpdate();
    List<?> owners =
        entityManager
            .createNativeQuery(
                """
                SELECT pay_in_id FROM address_guard
                WHERE network_code = :network AND address = :address FOR UPDATE
                """)
            .setParameter("network", address.networkCode())
            .setParameter("address", address.value())
            .getResultList();
    return Optional.ofNullable((UUID) owners.getFirst());
  }

  private void limitLockWait() {
    entityManager.createNativeQuery("SET LOCAL lock_timeout = '2s'").executeUpdate();
  }
}
