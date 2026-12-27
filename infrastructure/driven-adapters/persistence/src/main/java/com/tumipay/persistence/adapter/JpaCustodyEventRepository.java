package com.tumipay.persistence.adapter;

import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.custodyevent.ReceivedCustodyEvent;
import com.tumipay.model.custodyevent.gateways.CustodyEventRepository;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.persistence.exception.StorageFailure;
import com.tumipay.persistence.mapper.TransferFactsFingerprint;
import com.tumipay.persistence.projection.StoredReceipt;
import com.tumipay.persistence.repository.CustodyGuardRepository;
import com.tumipay.persistence.repository.CustodyReceiptRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

public final class JpaCustodyEventRepository implements CustodyEventRepository {

  private final TransactionTemplate transaction;
  private final CustodyGuardRepository guards;
  private final CustodyReceiptRepository receipts;

  public JpaCustodyEventRepository(
      EntityManager entityManager, PlatformTransactionManager transactions) {
    this.transaction = StorageTransactions.independentWrite(transactions);
    this.guards = new CustodyGuardRepository(entityManager);
    this.receipts = new CustodyReceiptRepository(entityManager);
  }

  @Override
  public CustodyReceipt accept(ReceivedCustodyEvent received) {
    try {
      return transaction.execute(status -> acceptOnce(received));
    } catch (PersistenceException exception) {
      if (StorageFailure.isUniqueViolation(exception)) {
        return retryFromWinner(received);
      }
      throw StorageFailure.unavailable();
    } catch (TransactionException exception) {
      throw StorageFailure.unavailable();
    }
  }

  private CustodyReceipt retryFromWinner(ReceivedCustodyEvent received) {
    try {
      return transaction.execute(status -> acceptOnce(received));
    } catch (PersistenceException | TransactionException exception) {
      throw StorageFailure.unavailable();
    }
  }

  private CustodyReceipt acceptOnce(ReceivedCustodyEvent received) {
    byte[] bodyHash = TransferFactsFingerprint.sha256(received.body());
    Optional<StoredReceipt> existing =
        receipts.find(received.providerCode(), received.event().eventId());
    if (existing.isEmpty()) {
      return saveNew(received, bodyHash);
    }
    StoredReceipt original = existing.get();
    if (original.hasBody(bodyHash)) {
      return original.as(CustodyReceipt.Outcome.REPLAYED);
    }
    return saveConflict(original, received, bodyHash);
  }

  private CustodyReceipt saveNew(ReceivedCustodyEvent received, byte[] bodyHash) {
    UUID receiptId = UUID.randomUUID();
    receipts.insert(receiptId, received, bodyHash, lockRouting(received));
    return new CustodyReceipt(
        receiptId,
        received.event().eventId(),
        received.receivedAt(),
        CustodyReceipt.Outcome.ACCEPTED);
  }

  private Optional<String> lockRouting(ReceivedCustodyEvent received) {
    if (!guards.isRegisteredNetwork(received.event().identity().networkCode())) {
      return Optional.empty();
    }
    ChainAddress original = guards.registerObservation(received);
    guards.lockAddress(original);
    return Optional.of(original.value());
  }

  private CustodyReceipt saveConflict(
      StoredReceipt original, ReceivedCustodyEvent received, byte[] bodyHash) {
    original.routingAddress().ifPresent(routing -> lockConflicting(original, routing));
    if (receipts.insertConflict(original, received, bodyHash)) {
      receipts.reopen(original.receiptId(), received.receivedAt());
    }
    return original.as(CustodyReceipt.Outcome.CONFLICT);
  }

  private void lockConflicting(StoredReceipt original, String routing) {
    guards.markConflicting(original.identity());
    guards.lockAddress(new ChainAddress(original.identity().networkCode(), routing));
  }
}
