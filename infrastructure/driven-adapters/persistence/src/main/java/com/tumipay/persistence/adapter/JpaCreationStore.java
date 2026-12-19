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
import com.tumipay.persistence.mapper.CreationRecordMapper;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import com.tumipay.persistence.payload.CreationPayloads;
import com.tumipay.persistence.payload.StoredCreationReply;
import com.tumipay.persistence.repository.AddressAllocationRepository;
import com.tumipay.persistence.repository.PayInChangeRepository;
import com.tumipay.persistence.repository.PayInRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class JpaCreationStore implements CreationStore {

  private final EntityManager entityManager;
  private final TransactionTemplate transaction;
  private final AssetRegistry assets;
  private final Clock clock;
  private final CreationPayloads payloads;
  private final AddressAllocationRepository allocations;
  private final PayInChangeRepository changes;
  private final PayInRepository payIns;

  public JpaCreationStore(
      EntityManager entityManager,
      PlatformTransactionManager transactions,
      AssetRegistry assets,
      Clock clock,
      CreationPayloads payloads,
      int maximumAttempts,
      Duration leaseDuration) {
    this.entityManager = entityManager;
    this.assets = assets;
    this.clock = clock;
    this.payloads = payloads;
    this.transaction = new TransactionTemplate(transactions);
    this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.transaction.setTimeout(5);
    this.changes = new PayInChangeRepository(entityManager, payloads, assets);
    this.payIns = new PayInRepository(entityManager, assets);
    this.allocations =
        new AddressAllocationRepository(
            entityManager, assets, clock, maximumAttempts, leaseDuration);
  }

  @Override
  public Optional<CreationRecord> find(UUID merchantId, String idempotencyKey) {
    try {
      List<Object[]> rows =
          entityManager
              .createNativeQuery(
                  """
              SELECT pay_in_id, fingerprint, normalization_version, expiration_minutes, status
              FROM api_idempotency WHERE merchant_id = :merchant AND idempotency_key = :key
              """,
                  Object[].class)
              .setParameter("merchant", merchantId)
              .setParameter("key", idempotencyKey)
              .getResultList();
      return rows.stream().findFirst().map(CreationRecordMapper::fromRow);
    } catch (PersistenceException exception) {
      throw unavailable();
    }
  }

  @Override
  public CreationRecord reserve(NewPayIn order) {
    try {
      return transaction.execute(status -> insert(order));
    } catch (PersistenceException exception) {
      if (!isUniqueViolation(exception)) {
        throw unavailable();
      }
      return find(order.details().merchantId(), order.idempotencyKey())
          .orElseThrow(() -> new ApplicationProblem(ApplicationProblem.Kind.CLIENT_ORDER_CONFLICT));
    } catch (TransactionException exception) {
      throw unavailable();
    }
  }

  private CreationRecord insert(NewPayIn order) {
    UUID id = order.creation().payIn().id();
    entityManager.persist(PayInEntityMapper.payer(id, order.details().payer()));
    entityManager.flush();
    PayInEntity entity = PayInEntityMapper.newEntity(order);
    entityManager.persist(entity);
    entityManager.flush();
    for (Map.Entry<String, String> entry : order.details().metadata().entrySet()) {
      entityManager
          .createNativeQuery(
              "INSERT INTO pay_in_metadata(pay_in_id, name, value) VALUES (:id, :name, :value)")
          .setParameter("id", id)
          .setParameter("name", entry.getKey())
          .setParameter("value", entry.getValue())
          .executeUpdate();
    }
    insertReservation(order, id);
    changes.apply(entity, order.creation());
    return new CreationRecord(
        id,
        order.fingerprint(),
        order.normalizationVersion(),
        order.expirationMinutes(),
        CreationRecord.Status.PENDING);
  }

  private void insertReservation(NewPayIn order, UUID id) {
    entityManager
        .createNativeQuery(
            """
            INSERT INTO api_idempotency
                (merchant_id, idempotency_key, pay_in_id, fingerprint, normalization_version,
                 expiration_minutes, status)
            VALUES (:merchant, :key, :id, :fingerprint, :version, :expiration, 'PENDING')
            """)
        .setParameter("merchant", order.details().merchantId())
        .setParameter("key", order.idempotencyKey())
        .setParameter("id", id)
        .setParameter("fingerprint", order.fingerprint())
        .setParameter("version", order.normalizationVersion())
        .setParameter("expiration", order.expirationMinutes())
        .executeUpdate();
    entityManager
        .createNativeQuery(
            """
            INSERT INTO address_request(pay_in_id, provider_request_id, status, next_attempt_at)
            VALUES (:id, :id, 'PENDING', :due)
            """)
        .setParameter("id", id)
        .setParameter("due", order.creation().payIn().terms().createdAt())
        .executeUpdate();
  }

  @Override
  public AllocationClaim claim(UUID payInId) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("Allocation cannot run inside a caller transaction");
    }
    try {
      return transaction.execute(status -> allocations.claim(payInId));
    } catch (PersistenceException | TransactionException exception) {
      throw unavailable();
    }
  }

  @Override
  public CreationOutcome completeAllocation(
      AllocationLease lease,
      Optional<DepositAddress> address,
      Function<PayIn, PayInChange> decision) {
    try {
      return transaction.execute(status -> complete(lease, address, decision));
    } catch (AllocationLeaseLost exception) {
      return busy(lease.payInId());
    } catch (PersistenceException | TransactionException exception) {
      throw unavailable();
    }
  }

  private CreationOutcome complete(
      AllocationLease lease,
      Optional<DepositAddress> address,
      Function<PayIn, PayInChange> decision) {
    address.ifPresent(this::lockAddress);
    PayInEntity entity = payIns.lock(lease.payInId());
    allocations.requireCurrent(lease);
    PayIn before = payIns.restore(entity);
    PayInChange change = decision.apply(before);
    requireLineage(before, change);
    address.ifPresent(this::bindAddress);
    address.ifPresent(this::wakeObservations);
    changes.apply(entity, change);
    StoredCreationReply reply =
        address.isPresent()
            ? payloads.allocated(change.payIn().snapshot())
            : payloads.permanentFailure(lease.payInId());
    CreationRecord.Status completed =
        address.isPresent()
            ? CreationRecord.Status.ALLOCATED
            : CreationRecord.Status.PERMANENT_FAILURE;
    entityManager
        .createNativeQuery(
            """
            UPDATE api_idempotency SET status = :status, reply_status = :replyStatus, reply_body = :body
            WHERE pay_in_id = :id AND status = 'PENDING'
            """)
        .setParameter("status", completed.name())
        .setParameter("replyStatus", reply.status())
        .setParameter("body", reply.body())
        .setParameter("id", lease.payInId())
        .executeUpdate();
    allocations.complete(lease, address.isPresent());
    return new CreationOutcome(
        lease.payInId(),
        address.isPresent()
            ? CreationOutcome.Status.ALLOCATED
            : CreationOutcome.Status.PERMANENT_FAILURE,
        0);
  }

  @Override
  public CreationOutcome retryAllocation(AllocationLease lease) {
    try {
      return transaction.execute(status -> allocations.retry(lease));
    } catch (AllocationLeaseLost exception) {
      return busy(lease.payInId());
    } catch (PersistenceException | TransactionException exception) {
      throw unavailable();
    }
  }

  @Override
  public List<UUID> findDueAllocations(int limit) {
    try {
      return allocations.due(limit);
    } catch (PersistenceException exception) {
      throw unavailable();
    }
  }

  @Override
  public List<UUID> findExpiredUnpaid(int limit) {
    AddressAllocationRepository.requireLimit(limit);
    try {
      return entityManager
          .createNativeQuery(
              """
              SELECT id FROM pay_in WHERE state IN ('CREATED', 'AWAITING_PAYMENT')
              AND expires_at <= :now ORDER BY expires_at, id LIMIT :limit
              """,
              UUID.class)
          .setParameter("now", TimestampPrecision.canonical(clock.instant()))
          .setParameter("limit", limit)
          .getResultList();
    } catch (PersistenceException exception) {
      throw unavailable();
    }
  }

  @Override
  public void expireUnpaid(UUID payInId, Function<PayIn, PayInChange> decision) {
    try {
      transaction.executeWithoutResult(
          status -> {
            payIns.depositAddress(payInId).ifPresent(this::lockAddress);
            PayInEntity entity = payIns.lock(payInId);
            PayIn before = payIns.restore(entity);
            PayInChange change = decision.apply(before);
            requireLineage(before, change);
            changes.apply(entity, change);
          });
    } catch (PersistenceException | TransactionException exception) {
      throw unavailable();
    }
  }

  public StoredCreationReply storedReply(UUID payInId) {
    try {
      List<Object[]> rows =
          entityManager
              .createNativeQuery(
                  """
              SELECT reply_status, reply_body FROM api_idempotency
              WHERE pay_in_id = :id AND status <> 'PENDING'
              """,
                  Object[].class)
              .setParameter("id", payInId)
              .getResultList();
      if (rows.isEmpty()) {
        throw new IllegalStateException("Creation has no completed reply");
      }
      return new StoredCreationReply(
          ((Number) rows.getFirst()[0]).intValue(), (byte[]) rows.getFirst()[1]);
    } catch (PersistenceException exception) {
      throw unavailable();
    }
  }

  private void lockAddress(DepositAddress address) {
    entityManager.createNativeQuery("SET LOCAL lock_timeout = '2s'").executeUpdate();
    entityManager
        .createNativeQuery(
            """
            INSERT INTO address_guard(network_code, address) VALUES (:network, :address)
            ON CONFLICT (network_code, address) DO NOTHING
            """)
        .setParameter("network", address.address().networkCode())
        .setParameter("address", address.address().value())
        .executeUpdate();
    entityManager
        .createNativeQuery(
            """
            SELECT address FROM address_guard WHERE network_code = :network AND address = :address FOR UPDATE
            """)
        .setParameter("network", address.address().networkCode())
        .setParameter("address", address.address().value())
        .getSingleResult();
  }

  private void bindAddress(DepositAddress address) {
    int bound =
        entityManager
            .createNativeQuery(
                """
            UPDATE address_guard SET pay_in_id = :id
            WHERE network_code = :network AND address = :address
              AND (pay_in_id IS NULL OR pay_in_id = :id)
            """)
            .setParameter("id", address.payInId())
            .setParameter("network", address.address().networkCode())
            .setParameter("address", address.address().value())
            .executeUpdate();
    if (bound != 1) {
      throw new IllegalStateException("Deposit destination is already assigned");
    }
    entityManager
        .createNativeQuery(
            """
            INSERT INTO deposit_address(pay_in_id, network_code, address, provider_code)
            VALUES (:id, :network, :address, :provider)
            """)
        .setParameter("id", address.payInId())
        .setParameter("network", address.address().networkCode())
        .setParameter("address", address.address().value())
        .setParameter("provider", address.providerCode())
        .executeUpdate();
  }

  private void wakeObservations(DepositAddress address) {
    entityManager
        .createNativeQuery(
            """
            UPDATE custody_event
            SET status = 'PENDING', disposition = NULL, processed_at = NULL, attempts = 0,
                next_attempt_at = :now
            WHERE network_code = :network AND routing_address = :address
              AND (status IN ('PENDING', 'EXHAUSTED')
                   OR (status = 'QUARANTINED' AND disposition = 'UNKNOWN_ADDRESS'))
            """)
        .setParameter("now", TimestampPrecision.canonical(clock.instant()))
        .setParameter("network", address.address().networkCode())
        .setParameter("address", address.address().value())
        .executeUpdate();
  }

  private static void requireLineage(PayIn before, PayInChange change) {
    if (!change.before().equals(Optional.of(before.snapshot())) || change.journal().isPresent()) {
      throw new IllegalStateException(
          "Creation changes must preserve lineage without financial postings");
    }
  }

  private static boolean isUniqueViolation(PersistenceException exception) {
    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState())) {
        return true;
      }
    }
    return false;
  }

  private static CreationOutcome busy(UUID payInId) {
    return new CreationOutcome(payInId, CreationOutcome.Status.BUSY, 1);
  }

  private static ApplicationProblem unavailable() {
    return new ApplicationProblem(ApplicationProblem.Kind.STORAGE_UNAVAILABLE);
  }
}
