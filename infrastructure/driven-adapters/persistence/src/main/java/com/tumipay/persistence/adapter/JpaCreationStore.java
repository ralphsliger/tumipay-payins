package com.tumipay.persistence.adapter;

import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.creation.AllocationClaim;
import com.tumipay.model.creation.AllocationLease;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.model.creation.CreationRecord;
import com.tumipay.model.creation.NewPayIn;
import com.tumipay.model.creation.gateways.CreationStore;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.time.TimestampPrecision;
import com.tumipay.persistence.entity.PayInEntity;
import com.tumipay.persistence.exception.AllocationLeaseLost;
import com.tumipay.persistence.payload.CreationPayloads;
import com.tumipay.persistence.payload.StoredCreationReply;
import com.tumipay.persistence.repository.AddressAllocationRepository;
import com.tumipay.persistence.repository.CreationRepository;
import com.tumipay.persistence.repository.CustodyGuardRepository;
import com.tumipay.persistence.repository.DepositAddressRepository;
import com.tumipay.persistence.repository.PayInChangeRepository;
import com.tumipay.persistence.repository.PayInRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class JpaCreationStore implements CreationStore {

  private static final String UNIQUE_VIOLATION = "23505";

  private final TransactionTemplate transaction;
  private final Clock clock;
  private final CreationPayloads payloads;
  private final CreationRepository creations;
  private final AddressAllocationRepository allocations;
  private final DepositAddressRepository depositAddresses;
  private final CustodyGuardRepository guards;
  private final PayInRepository payIns;
  private final PayInChangeRepository changes;

  public JpaCreationStore(
      EntityManager entityManager,
      PlatformTransactionManager transactions,
      AssetRegistry assets,
      Clock clock,
      CreationPayloads payloads,
      int maximumAttempts,
      Duration leaseDuration) {
    this.clock = clock;
    this.payloads = payloads;
    this.transaction = new TransactionTemplate(transactions);
    this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.transaction.setTimeout(5);
    this.creations = new CreationRepository(entityManager);
    this.allocations =
        new AddressAllocationRepository(
            entityManager, assets, clock, maximumAttempts, leaseDuration);
    this.depositAddresses = new DepositAddressRepository(entityManager);
    this.guards = new CustodyGuardRepository(entityManager);
    this.payIns = new PayInRepository(entityManager, assets);
    this.changes = new PayInChangeRepository(entityManager, payloads, assets);
  }

  @Override
  public Optional<CreationRecord> find(UUID merchantId, String idempotencyKey) {
    return orUnavailable(() -> creations.findByIdempotencyKey(merchantId, idempotencyKey));
  }

  @Override
  public CreationRecord reserve(NewPayIn order) {
    try {
      return transaction.execute(status -> saveOrder(order));
    } catch (PersistenceException exception) {
      if (isUniqueViolation(exception)) {
        return findConcurrentCreation(order);
      }
      throw unavailable();
    } catch (TransactionException exception) {
      throw unavailable();
    }
  }

  private CreationRecord saveOrder(NewPayIn order) {
    creations.savePayer(order);
    PayInEntity payIn = creations.savePayIn(order);
    creations.saveMetadata(order);
    CreationRecord creation = creations.saveIdempotencyKey(order);
    allocations.schedule(creation.payInId(), order.creation().payIn().terms().createdAt());
    changes.apply(payIn, order.creation());
    return creation;
  }

  private CreationRecord findConcurrentCreation(NewPayIn order) {
    return find(order.details().merchantId(), order.idempotencyKey())
        .orElseThrow(() -> new ApplicationProblem(ApplicationProblem.Kind.CLIENT_ORDER_CONFLICT));
  }

  @Override
  public AllocationClaim claim(UUID payInId) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("Allocation cannot run inside a caller transaction");
    }
    return inTransaction(() -> allocations.claim(payInId));
  }

  @Override
  public CreationOutcome completeAllocation(
      AllocationLease lease,
      Optional<DepositAddress> address,
      Function<PayIn, PayInChange> decision) {
    try {
      return inTransaction(
          () ->
              address
                  .map(allocated -> saveAddress(lease, allocated, decision))
                  .orElseGet(() -> saveRejection(lease, decision)));
    } catch (AllocationLeaseLost exception) {
      return busy(lease.payInId());
    }
  }

  private CreationOutcome saveAddress(
      AllocationLease lease, DepositAddress address, Function<PayIn, PayInChange> decision) {
    guards.lockAddress(address.address());
    PayInEntity payIn = payIns.lock(lease.payInId());
    allocations.requireCurrent(lease);
    PayInChange change = decide(payIn, decision);
    depositAddresses.assign(address);
    depositAddresses.requeueEarlyEvents(address, now());
    changes.apply(payIn, change);
    creations.saveReply(
        lease.payInId(),
        CreationRecord.Status.ALLOCATED,
        payloads.allocated(change.payIn().snapshot()));
    allocations.complete(lease, true);
    return new CreationOutcome(lease.payInId(), CreationOutcome.Status.ALLOCATED, 0);
  }

  private CreationOutcome saveRejection(
      AllocationLease lease, Function<PayIn, PayInChange> decision) {
    PayInEntity payIn = payIns.lock(lease.payInId());
    allocations.requireCurrent(lease);
    changes.apply(payIn, decide(payIn, decision));
    creations.saveReply(
        lease.payInId(),
        CreationRecord.Status.PERMANENT_FAILURE,
        payloads.permanentFailure(lease.payInId()));
    allocations.complete(lease, false);
    return new CreationOutcome(lease.payInId(), CreationOutcome.Status.PERMANENT_FAILURE, 0);
  }

  @Override
  public CreationOutcome retryAllocation(AllocationLease lease) {
    try {
      return inTransaction(() -> allocations.retry(lease));
    } catch (AllocationLeaseLost exception) {
      return busy(lease.payInId());
    }
  }

  @Override
  public List<UUID> findDueAllocations(int limit) {
    return orUnavailable(() -> allocations.due(limit));
  }

  @Override
  public List<UUID> findExpiredUnpaid(int limit) {
    AddressAllocationRepository.requireLimit(limit);
    return orUnavailable(() -> payIns.findExpiredUnpaid(now(), limit));
  }

  @Override
  public void expireUnpaid(UUID payInId, Function<PayIn, PayInChange> decision) {
    inTransaction(() -> saveExpiration(payInId, decision));
  }

  private PayInChange saveExpiration(UUID payInId, Function<PayIn, PayInChange> decision) {
    payIns.depositAddress(payInId).map(DepositAddress::address).ifPresent(guards::lockAddress);
    PayInEntity payIn = payIns.lock(payInId);
    PayInChange change = decide(payIn, decision);
    changes.apply(payIn, change);
    return change;
  }

  public StoredCreationReply storedReply(UUID payInId) {
    return orUnavailable(() -> creations.findReply(payInId))
        .orElseThrow(() -> new IllegalStateException("Creation has no completed reply"));
  }

  private PayInChange decide(PayInEntity entity, Function<PayIn, PayInChange> decision) {
    PayIn before = payIns.restore(entity);
    PayInChange change = decision.apply(before);
    if (!change.before().equals(Optional.of(before.snapshot())) || change.journal().isPresent()) {
      throw new IllegalStateException(
          "Creation changes must preserve lineage without financial postings");
    }
    return change;
  }

  private <T> T inTransaction(Supplier<T> operation) {
    return orUnavailable(() -> transaction.execute(status -> operation.get()));
  }

  private static <T> T orUnavailable(Supplier<T> operation) {
    try {
      return operation.get();
    } catch (PersistenceException | TransactionException exception) {
      throw unavailable();
    }
  }

  private static boolean isUniqueViolation(PersistenceException exception) {
    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState())) {
        return true;
      }
    }
    return false;
  }

  private Instant now() {
    return TimestampPrecision.canonical(clock.instant());
  }

  private static CreationOutcome busy(UUID payInId) {
    return new CreationOutcome(payInId, CreationOutcome.Status.BUSY, 1);
  }

  private static ApplicationProblem unavailable() {
    return new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
  }
}
