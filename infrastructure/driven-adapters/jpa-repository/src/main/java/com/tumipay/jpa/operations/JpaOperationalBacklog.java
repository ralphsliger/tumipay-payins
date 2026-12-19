package com.tumipay.jpa.operations;

import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.Set;

public final class JpaOperationalBacklog {

  public static final Set<String> NOTIFICATION_STATUSES =
      Set.of("PENDING", "IN_FLIGHT", "FAILED", "EXHAUSTED");
  public static final Set<String> CUSTODY_EVENT_STATUSES =
      Set.of("PENDING", "EXHAUSTED", "QUARANTINED");

  private final EntityManager entityManager;
  private final Clock clock;

  public JpaOperationalBacklog(EntityManager entityManager, Clock clock) {
    this.entityManager = entityManager;
    this.clock = clock;
  }

  public long notifications(String status) {
    requireKnown(NOTIFICATION_STATUSES, status);
    return count("SELECT count(*) FROM notification_delivery WHERE status = :status", status);
  }

  public long custodyEvents(String status) {
    requireKnown(CUSTODY_EVENT_STATUSES, status);
    return count("SELECT count(*) FROM custody_event WHERE status = :status", status);
  }

  public long oldestDueNotificationSeconds() {
    Number seconds =
        (Number)
            entityManager
                .createNativeQuery(
                    """
                    SELECT coalesce(floor(extract(epoch FROM (:now - min(next_attempt_at)))), 0)
                    FROM notification_delivery
                    WHERE status = 'PENDING' AND next_attempt_at <= :now
                    """)
                .setParameter("now", clock.instant())
                .getSingleResult();
    return seconds.longValue();
  }

  private long count(String sql, String status) {
    return ((Number)
            entityManager.createNativeQuery(sql).setParameter("status", status).getSingleResult())
        .longValue();
  }

  private static void requireKnown(Set<String> known, String status) {
    if (!known.contains(status)) {
      throw new IllegalArgumentException("Unknown work status");
    }
  }
}
