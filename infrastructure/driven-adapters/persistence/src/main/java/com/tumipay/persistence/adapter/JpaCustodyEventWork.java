package com.tumipay.persistence.adapter;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.custodyevent.EventDisposition;
import com.tumipay.model.custodyevent.EventFold;
import com.tumipay.model.custodyevent.EventLease;
import com.tumipay.model.custodyevent.FoldOutcome;
import com.tumipay.model.custodyevent.TransferGuard;
import com.tumipay.model.custodyevent.gateways.CustodyEventWork;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.time.TimestampPrecision;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.entity.PayInEntity;
import com.tumipay.persistence.exception.EventLeaseLost;
import com.tumipay.persistence.payload.NotificationPayloads;
import com.tumipay.persistence.projection.CustodyObservation;
import com.tumipay.persistence.repository.CustodyGuardRepository;
import com.tumipay.persistence.repository.CustodyObservationRepository;
import com.tumipay.persistence.repository.JournalRepository;
import com.tumipay.persistence.repository.PayInChangeRepository;
import com.tumipay.persistence.repository.PayInRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

public final class JpaCustodyEventWork implements CustodyEventWork {

  private static final Logger LOGGER = LoggerFactory.getLogger(JpaCustodyEventWork.class);
  private static final int EXHAUST_BATCH = 100;
  private static final long MAXIMUM_BACKOFF_SECONDS = 300;

  private final EntityManager entityManager;
  private final TransactionTemplate transaction;
  private final AssetRegistry assets;
  private final Clock clock;
  private final int maximumAttempts;
  private final Duration leaseDuration;
  private final CustodyGuardRepository guards;
  private final CustodyObservationRepository observations;
  private final PayInRepository payIns;
  private final PayInChangeRepository changes;
  private final JournalRepository journals;

  public JpaCustodyEventWork(
      EntityManager entityManager,
      PlatformTransactionManager transactions,
      AssetRegistry assets,
      Clock clock,
      NotificationPayloads payloads,
      int maximumAttempts,
      Duration leaseDuration) {
    this.entityManager = entityManager;
    this.transaction = new TransactionTemplate(transactions);
    this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.transaction.setTimeout(5);
    this.assets = assets;
    this.clock = clock;
    this.maximumAttempts = maximumAttempts;
    this.leaseDuration = leaseDuration;
    this.guards = new CustodyGuardRepository(entityManager);
    this.observations = new CustodyObservationRepository(entityManager);
    this.payIns = new PayInRepository(entityManager, assets);
    this.changes = new PayInChangeRepository(entityManager, payloads, assets);
    this.journals = new JournalRepository(entityManager, assets);
  }

  @Override
  public int exhaustAbandoned() {
    Instant now = now();
    Integer exhausted =
        transaction.execute(
            status ->
                entityManager
                    .createNativeQuery(
                        """
                        UPDATE custody_event
                        SET status = 'EXHAUSTED', processed_at = :now, last_failure = 'LEASE_EXPIRED',
                            lease_token = NULL, leased_until = NULL
                        WHERE id IN (
                            SELECT id FROM custody_event
                            WHERE status = 'PENDING' AND leased_until <= :now
                              AND attempts >= :maximum
                            ORDER BY leased_until, id
                            LIMIT :limit
                            FOR UPDATE SKIP LOCKED)
                        """)
                    .setParameter("now", now)
                    .setParameter("maximum", maximumAttempts)
                    .setParameter("limit", EXHAUST_BATCH)
                    .executeUpdate());
    return exhausted == null ? 0 : exhausted;
  }

  @Override
  public List<EventLease> claimDue(int limit) {
    Instant now = now();
    List<Object[]> rows =
        transaction.execute(
            status ->
                entityManager
                    .createNativeQuery(
                        """
                        UPDATE custody_event
                        SET lease_token = gen_random_uuid(), leased_until = :until,
                            attempts = attempts + 1
                        WHERE id IN (
                            SELECT id FROM custody_event
                            WHERE status = 'PENDING' AND next_attempt_at <= :now
                              AND attempts < :maximum
                              AND (leased_until IS NULL OR leased_until <= :now)
                            ORDER BY next_attempt_at, id LIMIT :limit
                            FOR UPDATE SKIP LOCKED)
                        RETURNING id, lease_token, attempts
                        """,
                        Object[].class)
                    .setParameter("until", now.plus(leaseDuration))
                    .setParameter("now", now)
                    .setParameter("maximum", maximumAttempts)
                    .setParameter("limit", limit)
                    .getResultList());
    return rows.stream()
        .map(row -> new EventLease((UUID) row[0], (UUID) row[1], ((Number) row[2]).intValue()))
        .toList();
  }

  @Override
  public void fold(EventLease lease, Function<EventFold, FoldOutcome> decision) {
    try {
      logFolded(transaction.execute(status -> foldLocked(lease, decision)));
    } catch (EventLeaseLost exception) {
      LOGGER.info("Custody receipt {} lease was lost before completion", lease.receiptId());
    } catch (DataIntegrityViolationException exception) {
      LOGGER.error("Custody receipt {} violated a database invariant", lease.receiptId());
      reschedule(lease, "INTEGRITY_VIOLATION");
    } catch (PersistenceException | TransactionException | DataAccessException exception) {
      LOGGER.warn("Custody receipt {} could not be folded and is rescheduled", lease.receiptId());
      reschedule(lease, "STORAGE_UNAVAILABLE");
    }
  }

  @Override
  public void reschedule(EventLease lease, String failure) {
    Instant now = now();
    transaction.executeWithoutResult(
        status ->
            entityManager
                .createNativeQuery(
                    """
                    UPDATE custody_event
                    SET last_failure = :failure, lease_token = NULL, leased_until = NULL,
                        next_attempt_at = :next,
                        status = CASE WHEN attempts >= :maximum THEN 'EXHAUSTED' ELSE 'PENDING' END,
                        processed_at = CASE WHEN attempts >= :maximum THEN CAST(:now AS TIMESTAMPTZ) END
                    WHERE id = :id AND lease_token = :token AND status = 'PENDING'
                    """)
                .setParameter("failure", failure)
                .setParameter("next", now.plus(backoff(lease.attempts())))
                .setParameter("maximum", maximumAttempts)
                .setParameter("now", now)
                .setParameter("id", lease.receiptId())
                .setParameter("token", lease.token())
                .executeUpdate());
  }

  private FoldedReceipt foldLocked(EventLease lease, Function<EventFold, FoldOutcome> decision) {
    CustodyObservation observation = observations.read(lease.receiptId());
    String network = observation.event().identity().networkCode();
    Optional<TransferGuard> guard =
        observation.routingAddress().map(routing -> lockGuard(observation));
    Optional<PayInEntity> owner =
        observation
            .routingAddress()
            .flatMap(routing -> guards.lockAddress(new ChainAddress(network, routing)))
            .map(payIns::lock);
    observations.requireLease(lease);
    Optional<PayIn> before = owner.map(payIns::restore);
    Optional<OnChainTransfer> projection =
        owner.flatMap(entity -> observations.projection(observation.event().identity(), guard));
    FoldOutcome outcome =
        decision.apply(
            new EventFold(
                lease,
                observation.event(),
                observation.deployment().flatMap(assets::findDeployment),
                guard,
                before,
                projection,
                owner.map(entity -> journals.accounts(entity.merchantId(), entity.deploymentId())),
                owner.flatMap(payIns::settlement),
                owner.isPresent()
                    && observations.otherUnresolved(
                        lease.receiptId(), network, observation.routingAddress().orElseThrow())));
    apply(lease, observation, owner, before, outcome);
    return new FoldedReceipt(
        lease.receiptId(),
        owner.map(PayInEntity::id),
        observation.event().identity(),
        outcome.disposition(),
        outcome.change().map(change -> change.payIn().state()));
  }

  private TransferGuard lockGuard(CustodyObservation observation) {
    Object[] row = guards.lockTransfer(observation.event().identity());
    Optional<AssetDeployment> deployment =
        Optional.ofNullable((UUID) row[2]).flatMap(assets::findDeployment);
    return CustodyObservationRepository.guard(observation.event().identity(), row, deployment);
  }

  private void apply(
      EventLease lease,
      CustodyObservation observation,
      Optional<PayInEntity> owner,
      Optional<PayIn> before,
      FoldOutcome outcome) {
    Instant now = now();
    outcome
        .projection()
        .ifPresent(transfer -> observations.save(owner.orElseThrow().id(), transfer, now));
    if (outcome.change().isPresent()) {
      PayInChange change = outcome.change().get();
      if (before.isEmpty() || !change.before().equals(Optional.of(before.get().snapshot()))) {
        throw new IllegalStateException("Observation changes must extend the locked pay-in");
      }
      changes.apply(owner.orElseThrow(), change);
    }
    observations.complete(lease, outcome.disposition(), now, now.plus(backoff(lease.attempts())));
  }

  private static void logFolded(FoldedReceipt folded) {
    LoggingEventBuilder entry =
        LOGGER
            .atInfo()
            .addKeyValue("receipt_id", folded.receiptId())
            .addKeyValue("network_code", folded.transfer().networkCode())
            .addKeyValue("tx_hash", folded.transfer().transactionHash())
            .addKeyValue("log_index", folded.transfer().logIndex())
            .addKeyValue("disposition", folded.disposition());
    folded.payInId().ifPresent(payInId -> entry.addKeyValue("pay_in_id", payInId));
    folded.state().ifPresent(state -> entry.addKeyValue("state", state));
    entry.log("Custody receipt folded");
  }

  private Instant now() {
    return TimestampPrecision.canonical(clock.instant());
  }

  private record FoldedReceipt(
      UUID receiptId,
      Optional<UUID> payInId,
      TransferIdentity transfer,
      EventDisposition disposition,
      Optional<PayInState> state) {}

  private static Duration backoff(int attempts) {
    int exponent = Math.min(Math.max(attempts - 1, 0), 9);
    return Duration.ofSeconds(Math.min(1L << exponent, MAXIMUM_BACKOFF_SECONDS));
  }
}
