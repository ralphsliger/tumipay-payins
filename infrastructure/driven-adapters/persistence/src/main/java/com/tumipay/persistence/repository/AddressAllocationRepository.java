package com.tumipay.persistence.repository;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.creation.AllocationClaim;
import com.tumipay.model.creation.AllocationLease;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.model.creation.CreationRecord;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.time.TimestampPrecision;
import com.tumipay.persistence.entity.PayInEntity;
import com.tumipay.persistence.exception.AllocationLeaseLost;
import com.tumipay.persistence.mapper.CreationRecordMapper;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AddressAllocationRepository {

  private static final Logger LOGGER = LoggerFactory.getLogger(AddressAllocationRepository.class);
  private static final long MAX_RETRY_SECONDS = 300;
  private final EntityManager entityManager;
  private final AssetRegistry assets;
  private final Clock clock;
  private final int maximumAttempts;
  private final Duration leaseDuration;

  public AddressAllocationRepository(
      EntityManager entityManager,
      AssetRegistry assets,
      Clock clock,
      int maximumAttempts,
      Duration leaseDuration) {
    if (maximumAttempts < 1 || maximumAttempts > 8) {
      throw new IllegalArgumentException("Allocation attempts must be between 1 and 8");
    }
    if (leaseDuration.compareTo(Duration.ofSeconds(1)) < 0
        || leaseDuration.compareTo(Duration.ofMinutes(5)) > 0) {
      throw new IllegalArgumentException("Allocation lease must be between 1 second and 5 minutes");
    }
    this.entityManager = entityManager;
    this.assets = assets;
    this.clock = clock;
    this.maximumAttempts = maximumAttempts;
    this.leaseDuration = leaseDuration;
  }

  public void schedule(UUID payInId, Instant firstAttemptAt) {
    entityManager
        .createNativeQuery(
            """
            INSERT INTO address_request(pay_in_id, provider_request_id, status, next_attempt_at)
            VALUES (:id, :id, 'PENDING', :due)
            """)
        .setParameter("id", payInId)
        .setParameter("due", firstAttemptAt)
        .executeUpdate();
  }

  public AllocationClaim claim(UUID payInId) {
    Row row = lock(payInId);
    CreationRecord creation = creation(payInId);
    if (creation.status() != CreationRecord.Status.PENDING) {
      return new AllocationClaim.Completed(creation);
    }
    Instant now = TimestampPrecision.canonical(clock.instant());
    if (row.status().equals("RETRY_EXHAUSTED")) {
      return new AllocationClaim.Deferred(MAX_RETRY_SECONDS, true);
    }
    if (row.hasLiveLease(now)) {
      return new AllocationClaim.Busy(secondsUntil(now, row.leasedUntil()));
    }
    if (row.isNotDue(now)) {
      return new AllocationClaim.Deferred(secondsUntil(now, row.nextAttemptAt()), false);
    }
    if (row.attempts() >= maximumAttempts) {
      exhaust(payInId, now, "LEASE_EXPIRED", row.attempts());
      return new AllocationClaim.Deferred(MAX_RETRY_SECONDS, true);
    }
    return acquire(payInId, row, now);
  }

  private AllocationClaim acquire(UUID payInId, Row row, Instant now) {
    long token = Math.incrementExact(row.token());
    int attempt = Math.incrementExact(row.attempts());
    entityManager
        .createNativeQuery(
            """
            UPDATE address_request SET status = 'CLAIMED', cycle_attempts = :attempt,
                total_attempts = total_attempts + 1, lease_token = :token,
                leased_until = :until, next_attempt_at = NULL
            WHERE pay_in_id = :id
            """)
        .setParameter("attempt", attempt)
        .setParameter("token", token)
        .setParameter("until", now.plus(leaseDuration))
        .setParameter("id", payInId)
        .executeUpdate();
    PayInEntity order = entityManager.find(PayInEntity.class, payInId);
    AssetDeployment deployment = assets.findDeployment(order.deploymentId()).orElseThrow();
    return new AllocationClaim.Acquired(
        new AllocationLease(payInId, order.merchantId(), deployment, token, attempt));
  }

  public void requireCurrent(AllocationLease lease) {
    Row row = lock(lease.payInId());
    Instant now = TimestampPrecision.canonical(clock.instant());
    if (row.token() != lease.token() || !row.hasLiveLease(now)) {
      throw new AllocationLeaseLost();
    }
  }

  public CreationOutcome retry(AllocationLease lease) {
    requireCurrent(lease);
    Instant now = TimestampPrecision.canonical(clock.instant());
    if (lease.attempt() >= maximumAttempts) {
      exhaust(lease.payInId(), now, "TEMPORARY_FAILURE", lease.attempt());
      return new CreationOutcome(
          lease.payInId(), CreationOutcome.Status.RETRY_EXHAUSTED, MAX_RETRY_SECONDS);
    }
    long delay = Math.min(MAX_RETRY_SECONDS, 1L << (lease.attempt() - 1));
    entityManager
        .createNativeQuery(
            """
            UPDATE address_request SET status = 'PENDING', leased_until = NULL,
                next_attempt_at = :due, last_failure = 'TEMPORARY_FAILURE', last_failed_at = :now
            WHERE pay_in_id = :id
            """)
        .setParameter("due", now.plusSeconds(delay))
        .setParameter("now", now)
        .setParameter("id", lease.payInId())
        .executeUpdate();
    return new CreationOutcome(lease.payInId(), CreationOutcome.Status.RETRYABLE, delay);
  }

  public void complete(AllocationLease lease, boolean allocated) {
    requireCurrent(lease);
    entityManager
        .createNativeQuery(
            """
            UPDATE address_request SET status = :status, leased_until = NULL, next_attempt_at = NULL
            WHERE pay_in_id = :id
            """)
        .setParameter("status", allocated ? "COMPLETED" : "PERMANENT_FAILURE")
        .setParameter("id", lease.payInId())
        .executeUpdate();
  }

  public List<UUID> due(int limit) {
    requireLimit(limit);
    return entityManager
        .createNativeQuery(
            """
            SELECT pay_in_id FROM address_request
            WHERE (status = 'PENDING' AND next_attempt_at <= :now)
               OR (status = 'CLAIMED' AND leased_until <= :now)
            ORDER BY coalesce(next_attempt_at, leased_until), pay_in_id LIMIT :limit
            """,
            UUID.class)
        .setParameter("now", TimestampPrecision.canonical(clock.instant()))
        .setParameter("limit", limit)
        .getResultList();
  }

  private Row lock(UUID payInId) {
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
            SELECT status, cycle_attempts, lease_token, leased_until, next_attempt_at
            FROM address_request WHERE pay_in_id = :id FOR UPDATE
            """,
                Object[].class)
            .setParameter("id", payInId)
            .getResultList();
    if (rows.isEmpty()) {
      throw new ApplicationProblem(ApplicationProblem.Kind.PAY_IN_NOT_FOUND);
    }
    Object[] row = rows.getFirst();
    return new Row(
        (String) row[0],
        ((Number) row[1]).intValue(),
        ((Number) row[2]).longValue(),
        row[3] == null ? null : PayInEntityMapper.instant(row[3]),
        row[4] == null ? null : PayInEntityMapper.instant(row[4]));
  }

  private CreationRecord creation(UUID payInId) {
    Object[] row =
        (Object[])
            entityManager
                .createNativeQuery(
                    """
            SELECT pay_in_id, fingerprint, normalization_version, expiration_minutes, status
            FROM api_idempotency WHERE pay_in_id = :id
            """,
                    Object[].class)
                .setParameter("id", payInId)
                .getSingleResult();
    return CreationRecordMapper.fromRow(row);
  }

  private void exhaust(UUID payInId, Instant now, String failure, int attempts) {
    entityManager
        .createNativeQuery(
            """
            UPDATE address_request SET status = 'RETRY_EXHAUSTED', leased_until = NULL,
                next_attempt_at = NULL, last_failure = :failure, last_failed_at = :now
            WHERE pay_in_id = :id
            """)
        .setParameter("failure", failure)
        .setParameter("now", now)
        .setParameter("id", payInId)
        .executeUpdate();
    LOGGER.warn("Address allocation exhausted payInId={} cycleAttempts={}", payInId, attempts);
  }

  public static void requireLimit(int limit) {
    if (limit < 1 || limit > 20) {
      throw new IllegalArgumentException("Allocation batch must be between 1 and 20");
    }
  }

  private static long secondsUntil(Instant now, Instant future) {
    return Math.max(1, Duration.between(now, future).toSeconds() + 1);
  }

  private record Row(
      String status, int attempts, long token, Instant leasedUntil, Instant nextAttemptAt) {

    boolean hasLiveLease(Instant now) {
      return status.equals("CLAIMED") && leasedUntil.isAfter(now);
    }

    boolean isNotDue(Instant now) {
      return status.equals("PENDING") && nextAttemptAt.isAfter(now);
    }
  }
}
