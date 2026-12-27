package com.tumipay.persistence.adapter;

import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.gateways.PayInReadStore;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.PayInDetails;
import com.tumipay.model.payin.query.TransferPage;
import com.tumipay.persistence.exception.StorageFailure;
import com.tumipay.persistence.repository.PayInRepository;
import com.tumipay.persistence.repository.StateHistoryRepository;
import com.tumipay.persistence.repository.TransferRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

public final class JpaPayInReadStore implements PayInReadStore {

  private static final int DETAIL_PAGE_SIZE = 20;
  private static final int MAXIMUM_PAGE_SIZE = 100;

  private final TransactionTemplate snapshotRead;
  private final PayInRepository payIns;
  private final TransferRepository transfers;
  private final StateHistoryRepository history;

  public JpaPayInReadStore(
      EntityManager entityManager, AssetRegistry assets, PlatformTransactionManager transactions) {
    this.snapshotRead = StorageTransactions.snapshotRead(transactions);
    this.payIns = new PayInRepository(entityManager, assets);
    this.transfers = new TransferRepository(entityManager);
    this.history = new StateHistoryRepository(entityManager);
  }

  @Override
  public PayInDetails detail(UUID payInId) {
    return inSnapshot(
        () -> {
          PayInSnapshot payIn =
              payIns.findSnapshot(payInId).orElseThrow(JpaPayInReadStore::payInNotFound);
          return new PayInDetails(
              payIn,
              transfers.findPage(payInId, DETAIL_PAGE_SIZE, Optional.empty()),
              history.findPage(payInId, DETAIL_PAGE_SIZE, Optional.empty()));
        });
  }

  @Override
  public HistoryPage history(UUID payInId, int limit, Optional<HistoryPage.Cursor> cursor) {
    requireLimit(limit);
    return inSnapshot(
        () -> {
          requirePayIn(payInId);
          requireSamePayIn(payInId, cursor.map(HistoryPage.Cursor::payInId));
          return history.findPage(payInId, limit, cursor);
        });
  }

  @Override
  public TransferPage transfers(UUID payInId, int limit, Optional<TransferPage.Cursor> cursor) {
    requireLimit(limit);
    return inSnapshot(
        () -> {
          requirePayIn(payInId);
          requireSamePayIn(payInId, cursor.map(TransferPage.Cursor::payInId));
          return transfers.findPage(payInId, limit, cursor);
        });
  }

  private <T> T inSnapshot(Supplier<T> read) {
    try {
      return snapshotRead.execute(status -> read.get());
    } catch (PersistenceException | TransactionException exception) {
      throw StorageFailure.unavailable();
    }
  }

  private void requirePayIn(UUID payInId) {
    if (!payIns.exists(payInId)) {
      throw payInNotFound();
    }
  }

  private static void requireSamePayIn(UUID payInId, Optional<UUID> cursorPayInId) {
    if (cursorPayInId.isPresent() && !cursorPayInId.get().equals(payInId)) {
      throw ApplicationProblem.invalid("cursor");
    }
  }

  private static void requireLimit(int limit) {
    if (limit < 1 || limit > MAXIMUM_PAGE_SIZE) {
      throw ApplicationProblem.invalid("limit");
    }
  }

  private static ApplicationProblem payInNotFound() {
    return new ApplicationProblem(ApplicationProblem.Kind.PAY_IN_NOT_FOUND);
  }
}
