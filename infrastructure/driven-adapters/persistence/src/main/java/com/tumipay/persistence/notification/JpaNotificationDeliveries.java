package com.tumipay.persistence.notification;

import com.tumipay.model.notificationdelivery.DeliveryCompletion;
import com.tumipay.model.notificationdelivery.DeliveryResult;
import com.tumipay.model.notificationdelivery.DeliveryStatus;
import com.tumipay.model.notificationdelivery.FailureCategory;
import com.tumipay.model.notificationdelivery.NotificationDelivery;
import com.tumipay.model.notificationdelivery.StoppedNotification;
import com.tumipay.model.notificationdelivery.gateways.NotificationDeliveryRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

public final class JpaNotificationDeliveries implements NotificationDeliveryRepository {
  private static final String CLAIM =
      """
      WITH next AS (
          SELECT candidate.notification_id
          FROM notification_delivery candidate
          WHERE %s
            AND NOT EXISTS (
                SELECT 1 FROM notification_delivery earlier
                WHERE earlier.pay_in_id = candidate.pay_in_id
                  AND earlier.sequence < candidate.sequence
                  AND earlier.status <> 'DELIVERED')
          ORDER BY %s, candidate.notification_id
          LIMIT 1
          FOR UPDATE OF candidate SKIP LOCKED)
      UPDATE notification_delivery delivery
      SET status = 'IN_FLIGHT', attempts = delivery.attempts + 1,
          lease_token = delivery.lease_token + 1, leased_until = :until
      FROM next, outbox_notification notification
      WHERE delivery.notification_id = next.notification_id
        AND notification.id = delivery.notification_id
      RETURNING delivery.notification_id, delivery.pay_in_id, delivery.sequence,
          notification.destination, notification.signing_key_reference,
          notification.payload, delivery.attempts, delivery.lease_token
      """;
  private static final String CLAIM_EXPIRED_LEASE =
      CLAIM.formatted(
          "candidate.status = 'IN_FLIGHT' AND candidate.leased_until <= :now"
              + " AND candidate.attempts < :maximum",
          "candidate.leased_until");
  private static final String CLAIM_DUE_PENDING =
      CLAIM.formatted(
          "candidate.status = 'PENDING' AND candidate.next_attempt_at <= :now",
          "candidate.next_attempt_at");

  private final EntityManager entityManager;
  private final TransactionTemplate transaction;

  public JpaNotificationDeliveries(
      EntityManager entityManager, PlatformTransactionManager transactions) {
    this.entityManager = entityManager;
    this.transaction = new TransactionTemplate(transactions);
    this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.transaction.setTimeout(5);
  }

  @Override
  public List<StoppedNotification> exhaustAbandoned(int maximumAttempts, Instant now, int limit) {
    List<Object[]> rows =
        transaction.execute(
            status ->
                entityManager
                    .createNativeQuery(
                        """
                        UPDATE notification_delivery
                        SET status = 'EXHAUSTED', leased_until = NULL, last_failure = 'LEASE_EXPIRED'
                        WHERE notification_id IN (
                            SELECT notification_id FROM notification_delivery
                            WHERE status = 'IN_FLIGHT' AND leased_until <= :now
                              AND attempts >= :maximum
                            ORDER BY leased_until, notification_id LIMIT :limit
                            FOR UPDATE SKIP LOCKED)
                        RETURNING notification_id, pay_in_id
                        """,
                        Object[].class)
                    .setParameter("now", now)
                    .setParameter("maximum", maximumAttempts)
                    .setParameter("limit", limit)
                    .getResultList());
    List<StoppedNotification> exhausted = new ArrayList<>();
    for (Object[] row : rows) {
      exhausted.add(
          new StoppedNotification((UUID) row[0], (UUID) row[1], DeliveryStatus.EXHAUSTED));
    }
    return exhausted;
  }

  @Override
  public Optional<NotificationDelivery> claimNext(
      Instant now, Duration lease, int maximumAttempts) {
    List<Object[]> rows =
        transaction.execute(
            status -> {
              List<Object[]> expired =
                  claim(CLAIM_EXPIRED_LEASE, now, lease)
                      .setParameter("maximum", maximumAttempts)
                      .getResultList();
              return expired.isEmpty()
                  ? claim(CLAIM_DUE_PENDING, now, lease).getResultList()
                  : expired;
            });
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    Object[] row = rows.getFirst();
    return Optional.of(
        new NotificationDelivery(
            (UUID) row[0],
            (UUID) row[1],
            ((Number) row[2]).longValue(),
            URI.create((String) row[3]),
            (String) row[4],
            (byte[]) row[5],
            ((Number) row[6]).intValue(),
            ((Number) row[7]).longValue()));
  }

  private Query claim(String sql, Instant now, Duration lease) {
    return entityManager
        .createNativeQuery(sql, Object[].class)
        .setParameter("now", now)
        .setParameter("until", now.plus(lease));
  }

  @Override
  public boolean complete(DeliveryCompletion completion) {
    Boolean recorded = transaction.execute(status -> completeOnce(completion));
    return Boolean.TRUE.equals(recorded);
  }

  private boolean completeOnce(DeliveryCompletion completion) {
    int updated =
        switch (completion.status()) {
          case DELIVERED -> markDelivered(completion);
          case PENDING -> reschedule(completion);
          case FAILED, EXHAUSTED -> stop(completion);
        };
    if (updated == 0) {
      return false;
    }
    recordAttempt(completion);
    return true;
  }

  private int markDelivered(DeliveryCompletion completion) {
    return entityManager
        .createNativeQuery(
            """
            UPDATE notification_delivery
            SET status = 'DELIVERED', leased_until = NULL, delivered_at = :at, last_failure = NULL
            WHERE notification_id = :id AND status = 'IN_FLIGHT' AND lease_token = :token
            """)
        .setParameter("at", completion.finishedAt())
        .setParameter("id", completion.delivery().notificationId())
        .setParameter("token", completion.delivery().leaseToken())
        .executeUpdate();
  }

  private int reschedule(DeliveryCompletion completion) {
    return entityManager
        .createNativeQuery(
            """
            UPDATE notification_delivery
            SET status = 'PENDING', leased_until = NULL, next_attempt_at = :next,
                last_failure = :failure
            WHERE notification_id = :id AND status = 'IN_FLIGHT' AND lease_token = :token
            """)
        .setParameter("next", completion.nextAttemptAt().orElseThrow())
        .setParameter("failure", failureOf(completion.result()))
        .setParameter("id", completion.delivery().notificationId())
        .setParameter("token", completion.delivery().leaseToken())
        .executeUpdate();
  }

  private int stop(DeliveryCompletion completion) {
    return entityManager
        .createNativeQuery(
            """
            UPDATE notification_delivery
            SET status = :status, leased_until = NULL, last_failure = :failure
            WHERE notification_id = :id AND status = 'IN_FLIGHT' AND lease_token = :token
            """)
        .setParameter("status", completion.status().name())
        .setParameter("failure", failureOf(completion.result()))
        .setParameter("id", completion.delivery().notificationId())
        .setParameter("token", completion.delivery().leaseToken())
        .executeUpdate();
  }

  private void recordAttempt(DeliveryCompletion completion) {
    DeliveryResult result = completion.result();
    entityManager
        .createNativeQuery(
            """
            INSERT INTO notification_attempt
                (notification_id, attempt, lease_token, outcome, http_status, failure_category,
                 finished_at)
            VALUES (:id, :attempt, :token, :outcome, :code, :failure, :at)
            """)
        .setParameter("id", completion.delivery().notificationId())
        .setParameter("attempt", completion.delivery().attempt())
        .setParameter("token", completion.delivery().leaseToken())
        .setParameter("outcome", result.outcome().name())
        .setParameter(
            "code", result.statusCode().isPresent() ? result.statusCode().getAsInt() : null)
        .setParameter("failure", failureOf(result))
        .setParameter("at", completion.finishedAt())
        .executeUpdate();
  }

  private static String failureOf(DeliveryResult result) {
    return result.failure().map(JpaNotificationDeliveries::storedCategory).orElse(null);
  }

  private static String storedCategory(FailureCategory category) {
    return switch (category) {
      case REJECTED_STATUS -> "HTTP_STATUS";
      case TRANSPORT, REDIRECT, DESTINATION_REJECTED, SIGNING_KEY_UNAVAILABLE -> category.name();
    };
  }
}
