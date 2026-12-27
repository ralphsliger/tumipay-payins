package com.tumipay.persistence.repository;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.ReceivedCustodyEvent;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import com.tumipay.persistence.projection.StoredReceipt;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class CustodyReceiptRepository {

  private final EntityManager entityManager;

  public Optional<StoredReceipt> find(String providerCode, String eventId) {
    List<Tuple> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT id, event_id, received_at, body_sha256, network_code, transaction_hash,
                    log_index, routing_address
                FROM custody_event WHERE provider_code = :provider AND event_id = :event
                """,
                Tuple.class)
            .setParameter("provider", providerCode)
            .setParameter("event", eventId)
            .getResultList();
    return rows.stream().findFirst().map(CustodyReceiptRepository::storedReceipt);
  }

  private static StoredReceipt storedReceipt(Tuple row) {
    return new StoredReceipt(
        row.get("id", UUID.class),
        row.get("event_id", String.class),
        PayInEntityMapper.instant(row.get("received_at")),
        row.get("body_sha256", byte[].class),
        TransferIdentity.evm(
            row.get("network_code", String.class),
            row.get("transaction_hash", String.class),
            row.get("log_index", Number.class).intValue()),
        Optional.ofNullable(row.get("routing_address", String.class)));
  }

  public void insert(
      UUID receiptId, ReceivedCustodyEvent received, byte[] bodyHash, Optional<String> routing) {
    CustodyEvent event = received.event();
    entityManager
        .createNativeQuery(
            """
            INSERT INTO custody_event(id, provider_code, event_id, event_type, body, body_sha256,
                network_code, transaction_hash, log_index, source_address, destination_address,
                asset_code, token_contract, amount, block_number, confirmations, occurred_at,
                event_at, routing_address, deployment_id, received_at, status, next_attempt_at)
            VALUES (:id, :provider, :event, :type, :body, :hash, :network, :hashValue, :logIndex,
                :source, :destination, :asset, :token, :amount, :block, :confirmations, :occurred,
                :eventAt, :routing, :deployment, :received, 'PENDING', :received)
            """)
        .setParameter("id", receiptId)
        .setParameter("provider", received.providerCode())
        .setParameter("event", event.eventId())
        .setParameter("type", event.type().name())
        .setParameter("body", received.body())
        .setParameter("hash", bodyHash)
        .setParameter("network", event.identity().networkCode())
        .setParameter("hashValue", event.identity().transactionHash())
        .setParameter("logIndex", event.identity().logIndex())
        .setParameter("source", event.source().value())
        .setParameter("destination", event.destination().value())
        .setParameter("asset", event.assetCode().orElse(null))
        .setParameter("token", event.tokenContract().map(ChainAddress::value).orElse(null))
        .setParameter("amount", event.amount().value())
        .setParameter("block", event.blockNumber())
        .setParameter("confirmations", event.confirmations())
        .setParameter("occurred", event.occurredAt())
        .setParameter("eventAt", event.eventAt())
        .setParameter("routing", routing.orElse(null))
        .setParameter("deployment", received.deployment().map(AssetDeployment::id).orElse(null))
        .setParameter("received", received.receivedAt())
        .executeUpdate();
  }

  public boolean insertConflict(
      StoredReceipt original, ReceivedCustodyEvent received, byte[] bodyHash) {
    CustodyEvent claimed = received.event();
    return entityManager
            .createNativeQuery(
                """
            INSERT INTO custody_event_conflict(id, original_event_id, body, body_sha256,
                received_at, claimed_event_type, claimed_destination, claimed_amount,
                claimed_deployment_id, claimed_block_number, claimed_occurred_at)
            VALUES (:id, :original, :body, :hash, :at, :type, :destination, :amount,
                :deployment, :block, :occurred)
            ON CONFLICT (original_event_id, body_sha256) DO NOTHING
            """)
            .setParameter("id", UUID.randomUUID())
            .setParameter("original", original.receiptId())
            .setParameter("body", received.body())
            .setParameter("hash", bodyHash)
            .setParameter("at", received.receivedAt())
            .setParameter("type", claimed.type().name())
            .setParameter("destination", claimed.destination().value())
            .setParameter("amount", claimed.amount().value())
            .setParameter("deployment", received.deployment().map(AssetDeployment::id).orElse(null))
            .setParameter("block", claimed.blockNumber())
            .setParameter("occurred", claimed.occurredAt())
            .executeUpdate()
        == 1;
  }

  public void reopen(UUID receiptId, Instant dueAt) {
    entityManager
        .createNativeQuery(
            """
            UPDATE custody_event SET status = 'PENDING', disposition = NULL, processed_at = NULL,
                attempts = 0, next_attempt_at = :at
            WHERE id = :id
            """)
        .setParameter("at", dueAt)
        .setParameter("id", receiptId)
        .executeUpdate();
  }
}
