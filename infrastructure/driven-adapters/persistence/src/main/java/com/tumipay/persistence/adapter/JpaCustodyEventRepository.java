package com.tumipay.persistence.adapter;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.custodyevent.ReceivedCustodyEvent;
import com.tumipay.model.custodyevent.gateways.CustodyEventRepository;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import com.tumipay.persistence.mapper.TransferFactsFingerprint;
import com.tumipay.persistence.repository.CustodyGuardRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

public final class JpaCustodyEventRepository implements CustodyEventRepository {

  private final EntityManager entityManager;
  private final TransactionTemplate transaction;
  private final CustodyGuardRepository guards;

  public JpaCustodyEventRepository(
      EntityManager entityManager, PlatformTransactionManager transactions) {
    this.entityManager = entityManager;
    this.transaction = new TransactionTemplate(transactions);
    this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.transaction.setTimeout(5);
    this.guards = new CustodyGuardRepository(entityManager);
  }

  @Override
  public CustodyReceipt accept(ReceivedCustodyEvent received) {
    try {
      return transaction.execute(status -> acceptOnce(received));
    } catch (PersistenceException exception) {
      if (!isUniqueViolation(exception)) {
        throw unavailable();
      }
      return retryFromWinner(received);
    } catch (TransactionException exception) {
      throw unavailable();
    }
  }

  private CustodyReceipt retryFromWinner(ReceivedCustodyEvent received) {
    try {
      return transaction.execute(status -> acceptOnce(received));
    } catch (PersistenceException | TransactionException exception) {
      throw unavailable();
    }
  }

  private CustodyReceipt acceptOnce(ReceivedCustodyEvent received) {
    CustodyEvent event = received.event();
    byte[] bodyHash = TransferFactsFingerprint.sha256(received.body());
    Optional<StoredReceipt> existing = find(received.providerCode(), event.eventId());
    if (existing.isPresent()) {
      return Arrays.equals(existing.get().bodyHash(), bodyHash)
          ? existing.get().receipt(CustodyReceipt.Outcome.REPLAYED)
          : recordConflict(existing.get(), received, bodyHash);
    }
    Optional<String> routing = Optional.empty();
    if (guards.isRegisteredNetwork(event.identity().networkCode())) {
      ChainAddress original = guards.registerObservation(received);
      guards.lockAddress(original);
      routing = Optional.of(original.value());
    }
    UUID receiptId = UUID.randomUUID();
    insert(receiptId, received, bodyHash, routing);
    return new CustodyReceipt(
        receiptId, event.eventId(), received.receivedAt(), CustodyReceipt.Outcome.ACCEPTED);
  }

  private CustodyReceipt recordConflict(
      StoredReceipt original, ReceivedCustodyEvent received, byte[] bodyHash) {
    original
        .routingAddress()
        .ifPresent(
            routing -> {
              guards.markConflicting(original.identity());
              guards.lockAddress(new ChainAddress(original.identity().networkCode(), routing));
            });
    if (!insertConflict(original, received, bodyHash)) {
      return original.receipt(CustodyReceipt.Outcome.CONFLICT);
    }
    entityManager
        .createNativeQuery(
            """
            UPDATE custody_event SET status = 'PENDING', disposition = NULL, processed_at = NULL,
                attempts = 0, next_attempt_at = :at
            WHERE id = :id
            """)
        .setParameter("at", received.receivedAt())
        .setParameter("id", original.receiptId())
        .executeUpdate();
    return original.receipt(CustodyReceipt.Outcome.CONFLICT);
  }

  private boolean insertConflict(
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

  private Optional<StoredReceipt> find(String providerCode, String eventId) {
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT id, event_id, received_at, body_sha256, network_code, transaction_hash,
                    log_index, routing_address
                FROM custody_event WHERE provider_code = :provider AND event_id = :event
                """,
                Object[].class)
            .setParameter("provider", providerCode)
            .setParameter("event", eventId)
            .getResultList();
    return rows.stream().findFirst().map(StoredReceipt::fromRow);
  }

  private void insert(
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

  private static boolean isUniqueViolation(RuntimeException exception) {
    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState())) {
        return true;
      }
    }
    return false;
  }

  private static ApplicationProblem unavailable() {
    return new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
  }

  private record StoredReceipt(
      UUID receiptId,
      String eventId,
      Instant receivedAt,
      byte[] bodyHash,
      TransferIdentity identity,
      Optional<String> routingAddress) {

    static StoredReceipt fromRow(Object[] row) {
      return new StoredReceipt(
          (UUID) row[0],
          (String) row[1],
          PayInEntityMapper.instant(row[2]),
          (byte[]) row[3],
          TransferIdentity.evm((String) row[4], (String) row[5], ((Number) row[6]).intValue()),
          Optional.ofNullable((String) row[7]));
    }

    CustodyReceipt receipt(CustodyReceipt.Outcome outcome) {
      return new CustodyReceipt(receiptId, eventId, receivedAt, outcome);
    }
  }
}
