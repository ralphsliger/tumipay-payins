package com.tumipay.persistence.repository;

import com.tumipay.model.creation.CreationRecord;
import com.tumipay.model.creation.NewPayIn;
import com.tumipay.persistence.entity.PayInEntity;
import com.tumipay.persistence.mapper.CreationRecordMapper;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import com.tumipay.persistence.payload.StoredCreationReply;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class CreationRepository {

  private final EntityManager entityManager;

  public Optional<CreationRecord> findByIdempotencyKey(UUID merchantId, String idempotencyKey) {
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
  }

  public void savePayer(NewPayIn order) {
    UUID payInId = order.creation().payIn().id();
    entityManager.persist(PayInEntityMapper.payer(payInId, order.details().payer()));
    entityManager.flush();
  }

  public PayInEntity savePayIn(NewPayIn order) {
    PayInEntity payIn = PayInEntityMapper.newEntity(order);
    entityManager.persist(payIn);
    entityManager.flush();
    return payIn;
  }

  public void saveMetadata(NewPayIn order) {
    for (Map.Entry<String, String> entry : order.details().metadata().entrySet()) {
      entityManager
          .createNativeQuery(
              "INSERT INTO pay_in_metadata(pay_in_id, name, value) VALUES (:id, :name, :value)")
          .setParameter("id", order.creation().payIn().id())
          .setParameter("name", entry.getKey())
          .setParameter("value", entry.getValue())
          .executeUpdate();
    }
  }

  public CreationRecord saveIdempotencyKey(NewPayIn order) {
    CreationRecord creation =
        new CreationRecord(
            order.creation().payIn().id(),
            order.fingerprint(),
            order.normalizationVersion(),
            order.expirationMinutes(),
            CreationRecord.Status.PENDING);
    entityManager
        .createNativeQuery(
            """
            INSERT INTO api_idempotency
                (merchant_id, idempotency_key, pay_in_id, fingerprint, normalization_version,
                 expiration_minutes, status)
            VALUES (:merchant, :key, :id, :fingerprint, :version, :expiration, :status)
            """)
        .setParameter("merchant", order.details().merchantId())
        .setParameter("key", order.idempotencyKey())
        .setParameter("id", creation.payInId())
        .setParameter("fingerprint", creation.fingerprint())
        .setParameter("version", creation.normalizationVersion())
        .setParameter("expiration", creation.expirationMinutes())
        .setParameter("status", creation.status().name())
        .executeUpdate();
    return creation;
  }

  public void saveReply(UUID payInId, CreationRecord.Status status, StoredCreationReply reply) {
    entityManager
        .createNativeQuery(
            """
            UPDATE api_idempotency SET status = :status, reply_status = :replyStatus, reply_body = :body
            WHERE pay_in_id = :id AND status = 'PENDING'
            """)
        .setParameter("status", status.name())
        .setParameter("replyStatus", reply.status())
        .setParameter("body", reply.body())
        .setParameter("id", payInId)
        .executeUpdate();
  }

  public Optional<StoredCreationReply> findReply(UUID payInId) {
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
    return rows.stream()
        .findFirst()
        .map(row -> new StoredCreationReply(((Number) row[0]).intValue(), (byte[]) row[1]));
  }
}
